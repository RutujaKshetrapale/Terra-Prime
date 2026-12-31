package dev.terraprime.codeintel.connector.sample;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.codeintel.config.SampleConnectorProperties;
import dev.terraprime.codeintel.connector.ConnectorProvider;
import dev.terraprime.codeintel.connector.SourceControlConnector;
import dev.terraprime.codeintel.connector.exception.ConnectorNotFoundException;
import dev.terraprime.codeintel.connector.model.ConnectorAuthContext;
import dev.terraprime.codeintel.connector.model.InstallationConnectionContext;
import dev.terraprime.codeintel.connector.model.InstallationMetadata;
import dev.terraprime.codeintel.connector.model.RemoteBranchMetadata;
import dev.terraprime.codeintel.connector.model.RemoteChangedFile;
import dev.terraprime.codeintel.connector.model.RemoteCommitMetadata;
import dev.terraprime.codeintel.connector.model.RemotePullRequestMetadata;
import dev.terraprime.codeintel.connector.model.RemoteRepositoryMetadata;
import dev.terraprime.codeintel.connector.model.RemoteSourceFile;
import dev.terraprime.codeintel.connector.model.RepositoryAccessCheck;
import dev.terraprime.codeintel.domain.RepositoryVisibility;
import dev.terraprime.codeintel.extraction.SourceSanitizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic local/CI {@link SourceControlConnector} backed by committed JSON fixtures.
 * Allows end-to-end discovery, synchronization, and full/incremental scan job verification
 * without real GitHub App credentials. Never used as a silent fallback for failed GITHUB calls.
 */
@Component
@ConditionalOnProperty(prefix = "app.codeintel.sample-connector", name = "enabled", havingValue = "true", matchIfMissing = true)
public class SampleRepositoryConnector implements SourceControlConnector {

    private final SampleFixtureCatalog catalog;
    private final ResourceLoader resourceLoader;

    public SampleRepositoryConnector(
            SampleConnectorProperties properties,
            ResourceLoader resourceLoader,
            ObjectMapper objectMapper) {
        this.resourceLoader = resourceLoader;
        Resource resource = resourceLoader.getResource(properties.fixturePath());
        try (InputStream is = resource.getInputStream()) {
            this.catalog = objectMapper.readValue(is, SampleFixtureCatalog.class);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load sample repository fixtures from " + properties.fixturePath(), ex);
        }
    }

    @Override
    public ConnectorProvider provider() {
        return ConnectorProvider.SAMPLE;
    }

    @Override
    public ConnectorAuthContext authenticateInstallation(InstallationConnectionContext context) {
        return new ConnectorAuthContext(
                ConnectorProvider.SAMPLE,
                catalog.installation().externalInstallationId(),
                "sample-ephemeral-token",
                Instant.now().plusSeconds(3600));
    }

    @Override
    public void invalidateAuthentication(InstallationConnectionContext context) {
        // No-op for deterministic fixture connector
    }

    @Override
    public InstallationMetadata getInstallationMetadata(InstallationConnectionContext context) {
        FixtureInstallation inst = catalog.installation();
        return new InstallationMetadata(
                inst.externalInstallationId(),
                inst.accountLogin(),
                inst.accountType(),
                inst.repositorySelection(),
                inst.permissions(),
                false);
    }

    @Override
    public List<RemoteRepositoryMetadata> listAccessibleRepositories(InstallationConnectionContext context) {
        return catalog.repositories().stream()
                .map(SampleRepositoryConnector::toRemoteRepo)
                .toList();
    }

    @Override
    public RemoteRepositoryMetadata getRepositoryMetadata(
            InstallationConnectionContext context,
            String owner,
            String repositoryName) {
        return toRemoteRepo(findFixtureRepo(owner, repositoryName));
    }

    @Override
    public List<RemoteBranchMetadata> listBranches(
            InstallationConnectionContext context,
            String owner,
            String repositoryName) {
        FixtureRepository repo = findFixtureRepo(owner, repositoryName);
        return repo.branches().stream()
                .map(b -> new RemoteBranchMetadata(b.name(), b.latestCommitSha(), b.isDefault()))
                .toList();
    }

    @Override
    public List<RemoteCommitMetadata> listCommits(
            InstallationConnectionContext context,
            String owner,
            String repositoryName,
            String branch,
            int limit) {
        FixtureRepository repo = findFixtureRepo(owner, repositoryName);
        int bounded = Math.min(Math.max(limit, 1), 100);
        return repo.commits().stream()
                .filter(c -> branch == null || branch.isBlank() || branch.equals(c.branch()))
                .limit(bounded)
                .map(SampleRepositoryConnector::toRemoteCommit)
                .toList();
    }

    @Override
    public RemoteCommitMetadata getCommitMetadata(
            InstallationConnectionContext context,
            String owner,
            String repositoryName,
            String commitSha) {
        FixtureRepository repo = findFixtureRepo(owner, repositoryName);
        return repo.commits().stream()
                .filter(c -> c.sha().equals(commitSha))
                .findFirst()
                .map(SampleRepositoryConnector::toRemoteCommit)
                .orElseThrow(() -> new ConnectorNotFoundException(
                        "Commit " + commitSha + " not found in sample repository " + repo.fullName()));
    }

    @Override
    public RemotePullRequestMetadata getPullRequestMetadata(
            InstallationConnectionContext context,
            String owner,
            String repositoryName,
            int pullRequestNumber) {
        FixtureRepository repo = findFixtureRepo(owner, repositoryName);
        return repo.pullRequests().stream()
                .filter(pr -> pr.number() == pullRequestNumber)
                .findFirst()
                .map(pr -> new RemotePullRequestMetadata(
                        pr.number(),
                        pr.title(),
                        pr.state(),
                        pr.baseBranch(),
                        pr.headBranch(),
                        pr.baseCommitSha(),
                        pr.headCommitSha(),
                        pr.authorLogin()))
                .orElseThrow(() -> new ConnectorNotFoundException(
                        "Pull request #" + pullRequestNumber + " not found in sample repository " + repo.fullName()));
    }

    @Override
    public List<RemoteChangedFile> listChangedFiles(
            InstallationConnectionContext context,
            String owner,
            String repositoryName,
            String baseCommitSha,
            String headCommitSha) {
        FixtureRepository repo = findFixtureRepo(owner, repositoryName);
        // Validate both commits belong to the sample repository
        boolean baseExists = repo.commits().stream().anyMatch(c -> c.sha().equals(baseCommitSha));
        boolean headExists = repo.commits().stream().anyMatch(c -> c.sha().equals(headCommitSha));
        if (!baseExists || !headExists) {
            throw new ConnectorNotFoundException(
                    "Invalid commit range " + baseCommitSha + ".." + headCommitSha + " for " + repo.fullName());
        }
        String key = baseCommitSha + ".." + headCommitSha;
        List<FixtureChangedFile> files = repo.changedFilesByRange().getOrDefault(key, List.of());
        return files.stream()
                .map(f -> new RemoteChangedFile(f.path(), f.status(), f.additions(), f.deletions()))
                .toList();
    }

    @Override
    public RepositoryAccessCheck validateRepositoryAccess(
            InstallationConnectionContext context,
            String owner,
            String repositoryName) {
        try {
            RemoteRepositoryMetadata repo = getRepositoryMetadata(context, owner, repositoryName);
            return new RepositoryAccessCheck(true, false, "Sample repository accessible", repo);
        } catch (ConnectorNotFoundException ex) {
            return new RepositoryAccessCheck(false, true, ex.getMessage(), null);
        }
    }

    @Override
    public List<RemoteSourceFile> fetchSourceFiles(
            InstallationConnectionContext context,
            String owner,
            String repositoryName,
            String commitSha,
            List<String> pathsFilter) {
        FixtureRepository repo = findFixtureRepo(owner, repositoryName);
        if (repo.sourceFiles() == null || repo.sourceFiles().isEmpty()) {
            return List.of();
        }
        Set<String> filterSet = (pathsFilter == null || pathsFilter.isEmpty())
                ? Set.of()
                : Set.copyOf(pathsFilter);
        List<RemoteSourceFile> loaded = new ArrayList<>();
        for (String relativePath : repo.sourceFiles()) {
            String cleanPath = SourceSanitizer.normalizeAndValidatePath(relativePath);
            if (!filterSet.isEmpty() && !filterSet.contains(cleanPath)) {
                continue;
            }
            String classpathLocation = "classpath:fixtures/sample-scm/repos/" + repo.name() + "/" + cleanPath;
            Resource res = resourceLoader.getResource(classpathLocation);
            if (!res.exists()) {
                loaded.add(new RemoteSourceFile(cleanPath, "", 0L, "", true));
                continue;
            }
            try (InputStream is = res.getInputStream()) {
                String content = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                String blobSha = SourceSanitizer.sha256Hex(commitSha + ":" + cleanPath + ":" + content);
                loaded.add(new RemoteSourceFile(cleanPath, blobSha, content.length(), content, false));
            } catch (IOException ex) {
                throw new IllegalStateException("Failed reading sample source fixture " + classpathLocation, ex);
            }
        }
        return loaded;
    }

    private FixtureRepository findFixtureRepo(String owner, String repositoryName) {
        String fullName = owner + "/" + repositoryName;
        return catalog.repositories().stream()
                .filter(r -> r.fullName().equalsIgnoreCase(fullName))
                .findFirst()
                .orElseThrow(() -> new ConnectorNotFoundException("Sample repository not found: " + fullName));
    }

    private static RemoteRepositoryMetadata toRemoteRepo(FixtureRepository r) {
        return new RemoteRepositoryMetadata(
                r.externalRepositoryId(),
                r.owner(),
                r.name(),
                r.fullName(),
                r.description(),
                r.defaultBranch(),
                RepositoryVisibility.fromRemote(r.visibility(), true),
                r.archived(),
                r.htmlUrl(),
                true);
    }

    private static RemoteCommitMetadata toRemoteCommit(FixtureCommit c) {
        return new RemoteCommitMetadata(
                c.sha(),
                c.message(),
                c.authorName(),
                c.authorEmail(),
                Instant.parse(c.committedAt()),
                c.parentSha());
    }

    record SampleFixtureCatalog(
            FixtureInstallation installation,
            List<FixtureRepository> repositories
    ) {
    }

    record FixtureInstallation(
            long externalInstallationId,
            String accountLogin,
            String accountType,
            String repositorySelection,
            Map<String, String> permissions
    ) {
    }

    record FixtureRepository(
            long externalRepositoryId,
            String owner,
            String name,
            String fullName,
            String description,
            String defaultBranch,
            String visibility,
            boolean archived,
            String htmlUrl,
            List<FixtureBranch> branches,
            List<FixtureCommit> commits,
            List<FixturePullRequest> pullRequests,
            Map<String, List<FixtureChangedFile>> changedFilesByRange,
            List<String> sourceFiles
    ) {
    }

    record FixtureBranch(String name, String latestCommitSha, boolean isDefault) {
    }

    record FixtureCommit(
            String sha,
            String branch,
            String message,
            String authorName,
            String authorEmail,
            String committedAt,
            String parentSha
    ) {
    }

    record FixturePullRequest(
            int number,
            String title,
            String state,
            String baseBranch,
            String headBranch,
            String baseCommitSha,
            String headCommitSha,
            String authorLogin
    ) {
    }

    record FixtureChangedFile(String path, String status, int additions, int deletions) {
    }
}