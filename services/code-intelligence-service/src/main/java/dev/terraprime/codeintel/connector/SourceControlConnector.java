package dev.terraprime.codeintel.connector;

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

import java.util.List;

/**
 * Provider-agnostic Source Control Connector SPI.
 * Designed for GitHub App integrations first while enabling future GitLab and Bitbucket
 * connectors without changing repository discovery or scan job orchestration.
 */
public interface SourceControlConnector {

    ConnectorProvider provider();

    ConnectorAuthContext authenticateInstallation(InstallationConnectionContext context);

    void invalidateAuthentication(InstallationConnectionContext context);

    InstallationMetadata getInstallationMetadata(InstallationConnectionContext context);

    List<RemoteRepositoryMetadata> listAccessibleRepositories(InstallationConnectionContext context);

    RemoteRepositoryMetadata getRepositoryMetadata(
            InstallationConnectionContext context,
            String owner,
            String repositoryName);

    List<RemoteBranchMetadata> listBranches(
            InstallationConnectionContext context,
            String owner,
            String repositoryName);

    List<RemoteCommitMetadata> listCommits(
            InstallationConnectionContext context,
            String owner,
            String repositoryName,
            String branch,
            int limit);

    RemoteCommitMetadata getCommitMetadata(
            InstallationConnectionContext context,
            String owner,
            String repositoryName,
            String commitSha);

    RemotePullRequestMetadata getPullRequestMetadata(
            InstallationConnectionContext context,
            String owner,
            String repositoryName,
            int pullRequestNumber);

    List<RemoteChangedFile> listChangedFiles(
            InstallationConnectionContext context,
            String owner,
            String repositoryName,
            String baseCommitSha,
            String headCommitSha);

    RepositoryAccessCheck validateRepositoryAccess(
            InstallationConnectionContext context,
            String owner,
            String repositoryName);

    default List<RemoteSourceFile> fetchSourceFiles(
            InstallationConnectionContext context,
            String owner,
            String repositoryName,
            String commitSha,
            List<String> pathsFilter) {
        return List.of();
    }
}