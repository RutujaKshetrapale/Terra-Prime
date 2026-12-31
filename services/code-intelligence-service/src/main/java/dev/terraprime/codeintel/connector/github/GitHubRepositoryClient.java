package dev.terraprime.codeintel.connector.github;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.codeintel.config.GitHubAppProperties;
import dev.terraprime.codeintel.connector.exception.ConnectorAccessRevokedException;
import dev.terraprime.codeintel.connector.exception.ConnectorAuthenticationException;
import dev.terraprime.codeintel.connector.exception.ConnectorNotFoundException;
import dev.terraprime.codeintel.connector.exception.ConnectorTransientException;
import dev.terraprime.codeintel.connector.model.ConnectorAuthContext;
import dev.terraprime.codeintel.connector.model.InstallationMetadata;
import dev.terraprime.codeintel.connector.model.RemoteBranchMetadata;
import dev.terraprime.codeintel.connector.model.RemoteChangedFile;
import dev.terraprime.codeintel.connector.model.RemoteCommitMetadata;
import dev.terraprime.codeintel.connector.model.RemotePullRequestMetadata;
import dev.terraprime.codeintel.connector.model.RemoteRepositoryMetadata;
import dev.terraprime.codeintel.connector.model.RemoteSourceFile;
import dev.terraprime.codeintel.domain.RepositoryVisibility;
import dev.terraprime.codeintel.extraction.SourceSanitizer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * HTTP client for GitHub REST API v3 (GitHub.com, GHEC, and cloud-reachable GHES).
 * All installation-scoped calls mint/reuse short-lived installation access tokens via
 * {@link GitHubAppAuthenticator} without ever logging credentials.
 */
@Component
public class GitHubRepositoryClient {

    private final GitHubAppAuthenticator authenticator;
    private final GitHubAppProperties properties;
    private final ObjectMapper objectMapper;
    private final RestClient.Builder restClientBuilder;

    @Autowired
    public GitHubRepositoryClient(
            GitHubAppAuthenticator authenticator,
            GitHubAppProperties properties,
            ObjectMapper objectMapper) {
        this(authenticator, properties, objectMapper, RestClient.builder());
    }

    GitHubRepositoryClient(
            GitHubAppAuthenticator authenticator,
            GitHubAppProperties properties,
            ObjectMapper objectMapper,
            RestClient.Builder restClientBuilder) {
        this.authenticator = authenticator;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.restClientBuilder = restClientBuilder;
    }

    public InstallationMetadata getInstallationMetadata(String apiBaseUrl, long externalInstallationId) {
        String appJwt = authenticator.generateAppJwt();
        JsonNode root = executeGet(
                resolveBaseUrl(apiBaseUrl),
                "/app/installations/" + externalInstallationId,
                appJwt,
                externalInstallationId,
                false);
        JsonNode account = root.path("account");
        Map<String, String> permissions = new LinkedHashMap<>();
        JsonNode permsNode = root.path("permissions");
        if (permsNode.isObject()) {
            permsNode.fields().forEachRemaining(e -> permissions.put(e.getKey(), e.getValue().asText("")));
        }
        String rawAccountType = account.path("type").asText("Organization").toUpperCase();
        String accountType = "USER".equals(rawAccountType) ? "USER" : "ORGANIZATION";
        String selection = root.path("repository_selection").asText("selected").toUpperCase();
        boolean suspended = !root.path("suspended_at").isNull() && !root.path("suspended_at").asText("").isBlank();

        return new InstallationMetadata(
                root.path("id").asLong(externalInstallationId),
                account.path("login").asText("unknown"),
                accountType,
                "ALL".equals(selection) ? "ALL" : "SELECTED",
                permissions,
                suspended);
    }

    public List<RemoteRepositoryMetadata> listAccessibleRepositories(String apiBaseUrl, long externalInstallationId) {
        String resolvedBase = resolveBaseUrl(apiBaseUrl);
        List<RemoteRepositoryMetadata> results = new ArrayList<>();
        int page = 1;
        while (page <= 10) {
            ConnectorAuthContext auth = authenticator.getInstallationAccessToken(resolvedBase, externalInstallationId);
            JsonNode root = executeGet(
                    resolvedBase,
                    "/installation/repositories?per_page=100&page=" + page,
                    auth.accessToken(),
                    externalInstallationId,
                    true);
            JsonNode repos = root.path("repositories");
            if (!repos.isArray() || repos.isEmpty()) {
                break;
            }
            for (JsonNode repo : repos) {
                results.add(parseRepository(repo));
            }
            if (repos.size() < 100) {
                break;
            }
            page++;
        }
        return results;
    }

    public RemoteRepositoryMetadata getRepositoryMetadata(
            String apiBaseUrl,
            long externalInstallationId,
            String owner,
            String repositoryName) {
        String resolvedBase = resolveBaseUrl(apiBaseUrl);
        ConnectorAuthContext auth = authenticator.getInstallationAccessToken(resolvedBase, externalInstallationId);
        JsonNode root = executeGet(
                resolvedBase,
                "/repos/" + owner + "/" + repositoryName,
                auth.accessToken(),
                externalInstallationId,
                true);
        return parseRepository(root);
    }

    public List<RemoteBranchMetadata> listBranches(
            String apiBaseUrl,
            long externalInstallationId,
            String owner,
            String repositoryName,
            String defaultBranch) {
        String resolvedBase = resolveBaseUrl(apiBaseUrl);
        ConnectorAuthContext auth = authenticator.getInstallationAccessToken(resolvedBase, externalInstallationId);
        JsonNode root = executeGet(
                resolvedBase,
                "/repos/" + owner + "/" + repositoryName + "/branches?per_page=100",
                auth.accessToken(),
                externalInstallationId,
                true);
        List<RemoteBranchMetadata> branches = new ArrayList<>();
        if (root.isArray()) {
            for (JsonNode node : root) {
                String name = node.path("name").asText();
                String sha = node.path("commit").path("sha").asText("");
                branches.add(new RemoteBranchMetadata(name, sha, name.equals(defaultBranch)));
            }
        }
        return branches;
    }

    public List<RemoteCommitMetadata> listCommits(
            String apiBaseUrl,
            long externalInstallationId,
            String owner,
            String repositoryName,
            String branch,
            int limit) {
        String resolvedBase = resolveBaseUrl(apiBaseUrl);
        ConnectorAuthContext auth = authenticator.getInstallationAccessToken(resolvedBase, externalInstallationId);
        int bounded = Math.min(Math.max(limit, 1), 100);
        String uri = "/repos/" + owner + "/" + repositoryName + "/commits?per_page=" + bounded
                + (branch != null && !branch.isBlank() ? "&sha=" + branch : "");
        JsonNode root = executeGet(resolvedBase, uri, auth.accessToken(), externalInstallationId, true);
        List<RemoteCommitMetadata> commits = new ArrayList<>();
        if (root.isArray()) {
            for (JsonNode node : root) {
                commits.add(parseCommit(node));
            }
        }
        return commits;
    }

    public RemoteCommitMetadata getCommitMetadata(
            String apiBaseUrl,
            long externalInstallationId,
            String owner,
            String repositoryName,
            String commitSha) {
        String resolvedBase = resolveBaseUrl(apiBaseUrl);
        ConnectorAuthContext auth = authenticator.getInstallationAccessToken(resolvedBase, externalInstallationId);
        JsonNode root = executeGet(
                resolvedBase,
                "/repos/" + owner + "/" + repositoryName + "/commits/" + commitSha,
                auth.accessToken(),
                externalInstallationId,
                true);
        return parseCommit(root);
    }

    public RemotePullRequestMetadata getPullRequestMetadata(
            String apiBaseUrl,
            long externalInstallationId,
            String owner,
            String repositoryName,
            int pullRequestNumber) {
        String resolvedBase = resolveBaseUrl(apiBaseUrl);
        ConnectorAuthContext auth = authenticator.getInstallationAccessToken(resolvedBase, externalInstallationId);
        JsonNode root = executeGet(
                resolvedBase,
                "/repos/" + owner + "/" + repositoryName + "/pulls/" + pullRequestNumber,
                auth.accessToken(),
                externalInstallationId,
                true);
        return new RemotePullRequestMetadata(
                root.path("number").asInt(pullRequestNumber),
                root.path("title").asText(""),
                root.path("state").asText("open").toUpperCase(),
                root.path("base").path("ref").asText(""),
                root.path("head").path("ref").asText(""),
                root.path("base").path("sha").asText(""),
                root.path("head").path("sha").asText(""),
                root.path("user").path("login").asText(""));
    }

    public List<RemoteChangedFile> listChangedFiles(
            String apiBaseUrl,
            long externalInstallationId,
            String owner,
            String repositoryName,
            String baseCommitSha,
            String headCommitSha) {
        String resolvedBase = resolveBaseUrl(apiBaseUrl);
        ConnectorAuthContext auth = authenticator.getInstallationAccessToken(resolvedBase, externalInstallationId);
        JsonNode root = executeGet(
                resolvedBase,
                "/repos/" + owner + "/" + repositoryName + "/compare/" + baseCommitSha + "..." + headCommitSha,
                auth.accessToken(),
                externalInstallationId,
                true);
        List<RemoteChangedFile> files = new ArrayList<>();
        JsonNode filesNode = root.path("files");
        if (filesNode.isArray()) {
            for (JsonNode file : filesNode) {
                files.add(new RemoteChangedFile(
                        file.path("filename").asText(""),
                        file.path("status").asText("modified").toUpperCase(),
                        file.path("additions").asInt(0),
                        file.path("deletions").asInt(0)));
            }
        }
        return files;
    }

    public List<RemoteSourceFile> fetchSourceFiles(
            String apiBaseUrl,
            long externalInstallationId,
            String owner,
            String repositoryName,
            String commitSha,
            List<String> pathsFilter) {
        String resolvedBase = resolveBaseUrl(apiBaseUrl);
        ConnectorAuthContext auth = authenticator.getInstallationAccessToken(resolvedBase, externalInstallationId);
        JsonNode treeRoot = executeGet(
                resolvedBase,
                "/repos/" + owner + "/" + repositoryName + "/git/trees/" + commitSha + "?recursive=1",
                auth.accessToken(),
                externalInstallationId,
                true);
        JsonNode treeEntries = treeRoot.path("tree");
        if (!treeEntries.isArray()) {
            return List.of();
        }

        List<String> terraIgnore = loadTerraIgnore(
                resolvedBase, externalInstallationId, owner, repositoryName, treeEntries);
        Set<String> filterSet = (pathsFilter == null || pathsFilter.isEmpty())
                ? Set.of()
                : Set.copyOf(pathsFilter);

        List<RemoteSourceFile> results = new ArrayList<>();
        int maxFiles = 500;
        long maxFileBytes = 2L * 1024L * 1024L;

        for (JsonNode entry : treeEntries) {
            if (!"blob".equals(entry.path("type").asText(""))) {
                continue;
            }
            String rawPath = entry.path("path").asText("");
            String cleanPath;
            try {
                cleanPath = SourceSanitizer.normalizeAndValidatePath(rawPath);
            } catch (IllegalArgumentException ex) {
                continue;
            }
            if (!filterSet.isEmpty() && !filterSet.contains(cleanPath)) {
                continue;
            }
            if (SourceSanitizer.isIgnoredPath(cleanPath, terraIgnore)
                    || !SourceSanitizer.isCandidateSourceOrSpec(cleanPath)) {
                continue;
            }
            long size = entry.path("size").asLong(0L);
            if (size > maxFileBytes) {
                continue;
            }
            String blobSha = entry.path("sha").asText("");
            if (blobSha.isBlank()) {
                continue;
            }
            ConnectorAuthContext blobAuth = authenticator.getInstallationAccessToken(resolvedBase, externalInstallationId);
            JsonNode blobNode = executeGet(
                    resolvedBase,
                    "/repos/" + owner + "/" + repositoryName + "/git/blobs/" + blobSha,
                    blobAuth.accessToken(),
                    externalInstallationId,
                    true);
            String encoding = blobNode.path("encoding").asText("base64");
            String rawContent = blobNode.path("content").asText("");
            String decoded = "base64".equalsIgnoreCase(encoding)
                    ? new String(Base64.getMimeDecoder().decode(rawContent), StandardCharsets.UTF_8)
                    : rawContent;
            results.add(new RemoteSourceFile(cleanPath, blobSha, size, decoded, false));
            if (results.size() >= maxFiles) {
                break;
            }
        }
        return results;
    }

    private List<String> loadTerraIgnore(
            String resolvedBase,
            long externalInstallationId,
            String owner,
            String repositoryName,
            JsonNode treeEntries) {
        for (JsonNode entry : treeEntries) {
            if (".terraignore".equals(entry.path("path").asText("")) && "blob".equals(entry.path("type").asText(""))) {
                String sha = entry.path("sha").asText("");
                if (sha.isBlank()) {
                    return List.of();
                }
                ConnectorAuthContext auth = authenticator.getInstallationAccessToken(resolvedBase, externalInstallationId);
                JsonNode blob = executeGet(
                        resolvedBase,
                        "/repos/" + owner + "/" + repositoryName + "/git/blobs/" + sha,
                        auth.accessToken(),
                        externalInstallationId,
                        true);
                String decoded = new String(
                        Base64.getMimeDecoder().decode(blob.path("content").asText("")),
                        StandardCharsets.UTF_8);
                return List.of(decoded.split("\\R"));
            }
        }
        return List.of();
    }

    private JsonNode executeGet(
            String baseUrl,
            String uri,
            String bearerToken,
            long externalInstallationId,
            boolean installationScoped) {
        try {
            String raw = restClientBuilder.clone()
                    .baseUrl(baseUrl)
                    .build()
                    .get()
                    .uri(uri)
                    .header("Authorization", "Bearer " + bearerToken)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .retrieve()
                    .body(String.class);
            if (raw == null || raw.isBlank()) {
                throw new ConnectorTransientException("Empty response received from GitHub API");
            }
            return objectMapper.readTree(raw);
        } catch (RestClientResponseException ex) {
            int status = ex.getStatusCode().value();
            if (status == 401) {
                if (installationScoped) {
                    authenticator.invalidateInstallationToken(baseUrl, externalInstallationId);
                    throw new ConnectorAccessRevokedException(
                            "GitHub installation token rejected (HTTP 401) for installation " + externalInstallationId, ex);
                }
                throw new ConnectorAuthenticationException("GitHub App JWT rejected (HTTP 401)", ex);
            }
            if (status == 403) {
                if (installationScoped) {
                    authenticator.invalidateInstallationToken(baseUrl, externalInstallationId);
                    throw new ConnectorAccessRevokedException(
                            "GitHub access forbidden or installation suspended (HTTP 403)", ex);
                }
                throw new ConnectorAuthenticationException("GitHub App access forbidden (HTTP 403)", ex);
            }
            if (status == 404) {
                throw new ConnectorNotFoundException(
                        "GitHub resource not found or repository access removed (HTTP 404)", ex);
            }
            if (status == 422) {
                throw new ConnectorNotFoundException("Invalid GitHub commit or compare range (HTTP 422)", ex);
            }
            if (status == 429 || status >= 500) {
                throw new ConnectorTransientException("Transient GitHub API error (HTTP " + status + ")", ex);
            }
            throw new ConnectorTransientException("GitHub API request failed (HTTP " + status + ")", ex);
        } catch (ConnectorAccessRevokedException | ConnectorAuthenticationException | ConnectorNotFoundException |
                 ConnectorTransientException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new ConnectorTransientException("Failed to communicate with GitHub API", ex);
        }
    }

    private RemoteRepositoryMetadata parseRepository(JsonNode node) {
        String fullName = node.path("full_name").asText("");
        String name = node.path("name").asText("");
        String owner = node.path("owner").path("login").asText("");
        if (owner.isBlank() && fullName.contains("/")) {
            owner = fullName.substring(0, fullName.indexOf('/'));
        }
        boolean isPrivate = node.path("private").asBoolean(true);
        String rawVisibility = node.path("visibility").asText(isPrivate ? "private" : "public");
        return new RemoteRepositoryMetadata(
                node.path("id").asLong(),
                owner,
                name,
                fullName,
                node.path("description").isNull() ? null : node.path("description").asText(null),
                node.path("default_branch").asText("main"),
                RepositoryVisibility.fromRemote(rawVisibility, isPrivate),
                node.path("archived").asBoolean(false),
                node.path("html_url").asText(""),
                false);
    }

    private RemoteCommitMetadata parseCommit(JsonNode node) {
        JsonNode commit = node.path("commit");
        JsonNode author = commit.path("author");
        String dateRaw = author.path("date").asText("");
        Instant committedAt = dateRaw.isBlank() ? Instant.now() : Instant.parse(dateRaw);
        String parentSha = node.path("parents").isArray() && !node.path("parents").isEmpty()
                ? node.path("parents").get(0).path("sha").asText(null)
                : null;
        return new RemoteCommitMetadata(
                node.path("sha").asText(""),
                commit.path("message").asText(""),
                author.path("name").asText(""),
                author.path("email").asText(""),
                committedAt,
                parentSha);
    }

    private String resolveBaseUrl(String apiBaseUrl) {
        String resolved = (apiBaseUrl == null || apiBaseUrl.isBlank()) ? properties.apiBaseUrl() : apiBaseUrl.trim();
        return resolved.endsWith("/") ? resolved.substring(0, resolved.length() - 1) : resolved;
    }
}