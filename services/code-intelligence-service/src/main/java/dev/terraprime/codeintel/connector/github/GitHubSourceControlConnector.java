package dev.terraprime.codeintel.connector.github;

import dev.terraprime.codeintel.connector.ConnectorProvider;
import dev.terraprime.codeintel.connector.SourceControlConnector;
import dev.terraprime.codeintel.connector.exception.ConnectorAccessRevokedException;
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
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class GitHubSourceControlConnector implements SourceControlConnector {

    private final GitHubAppAuthenticator authenticator;
    private final GitHubRepositoryClient repositoryClient;

    public GitHubSourceControlConnector(
            GitHubAppAuthenticator authenticator,
            GitHubRepositoryClient repositoryClient) {
        this.authenticator = authenticator;
        this.repositoryClient = repositoryClient;
    }

    @Override
    public ConnectorProvider provider() {
        return ConnectorProvider.GITHUB;
    }

    @Override
    public ConnectorAuthContext authenticateInstallation(InstallationConnectionContext context) {
        return authenticator.getInstallationAccessToken(context.apiBaseUrl(), context.externalInstallationId());
    }

    @Override
    public void invalidateAuthentication(InstallationConnectionContext context) {
        authenticator.invalidateInstallationToken(context.apiBaseUrl(), context.externalInstallationId());
    }

    @Override
    public InstallationMetadata getInstallationMetadata(InstallationConnectionContext context) {
        return repositoryClient.getInstallationMetadata(context.apiBaseUrl(), context.externalInstallationId());
    }

    @Override
    public List<RemoteRepositoryMetadata> listAccessibleRepositories(InstallationConnectionContext context) {
        return repositoryClient.listAccessibleRepositories(context.apiBaseUrl(), context.externalInstallationId());
    }

    @Override
    public RemoteRepositoryMetadata getRepositoryMetadata(
            InstallationConnectionContext context,
            String owner,
            String repositoryName) {
        return repositoryClient.getRepositoryMetadata(
                context.apiBaseUrl(), context.externalInstallationId(), owner, repositoryName);
    }

    @Override
    public List<RemoteBranchMetadata> listBranches(
            InstallationConnectionContext context,
            String owner,
            String repositoryName) {
        RemoteRepositoryMetadata repo = getRepositoryMetadata(context, owner, repositoryName);
        return repositoryClient.listBranches(
                context.apiBaseUrl(), context.externalInstallationId(), owner, repositoryName, repo.defaultBranch());
    }

    @Override
    public List<RemoteCommitMetadata> listCommits(
            InstallationConnectionContext context,
            String owner,
            String repositoryName,
            String branch,
            int limit) {
        return repositoryClient.listCommits(
                context.apiBaseUrl(), context.externalInstallationId(), owner, repositoryName, branch, limit);
    }

    @Override
    public RemoteCommitMetadata getCommitMetadata(
            InstallationConnectionContext context,
            String owner,
            String repositoryName,
            String commitSha) {
        return repositoryClient.getCommitMetadata(
                context.apiBaseUrl(), context.externalInstallationId(), owner, repositoryName, commitSha);
    }

    @Override
    public RemotePullRequestMetadata getPullRequestMetadata(
            InstallationConnectionContext context,
            String owner,
            String repositoryName,
            int pullRequestNumber) {
        return repositoryClient.getPullRequestMetadata(
                context.apiBaseUrl(), context.externalInstallationId(), owner, repositoryName, pullRequestNumber);
    }

    @Override
    public List<RemoteChangedFile> listChangedFiles(
            InstallationConnectionContext context,
            String owner,
            String repositoryName,
            String baseCommitSha,
            String headCommitSha) {
        return repositoryClient.listChangedFiles(
                context.apiBaseUrl(), context.externalInstallationId(), owner, repositoryName, baseCommitSha, headCommitSha);
    }

    @Override
    public RepositoryAccessCheck validateRepositoryAccess(
            InstallationConnectionContext context,
            String owner,
            String repositoryName) {
        try {
            RemoteRepositoryMetadata metadata = getRepositoryMetadata(context, owner, repositoryName);
            return new RepositoryAccessCheck(true, false, "Repository accessible", metadata);
        } catch (ConnectorAccessRevokedException | ConnectorNotFoundException ex) {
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
        return repositoryClient.fetchSourceFiles(
                context.apiBaseUrl(), context.externalInstallationId(),
                owner, repositoryName, commitSha, pathsFilter);
    }
}