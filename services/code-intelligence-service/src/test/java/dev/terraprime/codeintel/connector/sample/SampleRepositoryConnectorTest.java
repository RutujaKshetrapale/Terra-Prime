package dev.terraprime.codeintel.connector.sample;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.terraprime.codeintel.config.SampleConnectorProperties;
import dev.terraprime.codeintel.connector.ConnectorProvider;
import dev.terraprime.codeintel.connector.SourceControlConnectorRegistry;
import dev.terraprime.codeintel.connector.exception.ConnectorException;
import dev.terraprime.codeintel.connector.exception.ConnectorNotFoundException;
import dev.terraprime.codeintel.connector.model.InstallationConnectionContext;
import dev.terraprime.codeintel.connector.model.RemoteBranchMetadata;
import dev.terraprime.codeintel.connector.model.RemoteChangedFile;
import dev.terraprime.codeintel.connector.model.RemoteCommitMetadata;
import dev.terraprime.codeintel.connector.model.RemoteRepositoryMetadata;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SampleRepositoryConnectorTest {

    private final SampleRepositoryConnector connector = new SampleRepositoryConnector(
            new SampleConnectorProperties(true, "classpath:fixtures/sample-scm/sample-repositories.json"),
            new DefaultResourceLoader(),
            new ObjectMapper());

    private final InstallationConnectionContext ctx = new InstallationConnectionContext(
            UUID.randomUUID(), UUID.randomUUID(), ConnectorProvider.SAMPLE, 990001L, "sample://local-fixtures");

    @Test
    void providesDeterministicRepositoriesBranchesCommitsAndChangedFiles() {
        assertThat(connector.provider()).isEqualTo(ConnectorProvider.SAMPLE);

        List<RemoteRepositoryMetadata> repos = connector.listAccessibleRepositories(ctx);
        assertThat(repos).hasSize(3);
        assertThat(repos).allMatch(RemoteRepositoryMetadata::sample);
        assertThat(repos).extracting(RemoteRepositoryMetadata::fullName)
                .containsExactly(
                        "terra-prime-samples/acme-payments-service",
                        "terra-prime-samples/acme-billing-python",
                        "terra-prime-samples/acme-checkout-web-ts");

        List<RemoteBranchMetadata> branches = connector.listBranches(
                ctx, "terra-prime-samples", "acme-payments-service");
        assertThat(branches).hasSize(2);
        assertThat(branches.getFirst().isDefault()).isTrue();
        assertThat(branches.getFirst().name()).isEqualTo("main");

        List<RemoteCommitMetadata> commits = connector.listCommits(
                ctx, "terra-prime-samples", "acme-payments-service", "main", 10);
        assertThat(commits).hasSize(2);

        List<RemoteChangedFile> changed = connector.listChangedFiles(
                ctx,
                "terra-prime-samples",
                "acme-payments-service",
                "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60001",
                "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60002");
        assertThat(changed).hasSize(2);
        assertThat(changed).extracting(RemoteChangedFile::path)
                .contains("src/main/java/com/acme/payments/PaymentController.java", "openapi/payments-v1.yaml");
    }

    @Test
    void rejectsInvalidCommitRangeAndNeverSilentlyFallsBackFromGitHub() {
        assertThatThrownBy(() -> connector.listChangedFiles(
                ctx,
                "terra-prime-samples",
                "acme-payments-service",
                "nonexistent-base",
                "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f60002"))
                .isInstanceOf(ConnectorNotFoundException.class);

        SourceControlConnectorRegistry registry = new SourceControlConnectorRegistry(List.of(connector));
        assertThat(registry.isSupported(ConnectorProvider.SAMPLE)).isTrue();
        assertThat(registry.isSupported(ConnectorProvider.GITHUB)).isFalse();
        assertThatThrownBy(() -> registry.requireConnector(ConnectorProvider.GITHUB))
                .isInstanceOf(ConnectorException.class)
                .hasMessageContaining("GITHUB");
    }
}