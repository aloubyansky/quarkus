package io.quarkus.bootstrap.resolver.maven;

import java.util.ArrayList;
import java.util.List;

import org.apache.maven.model.License;
import org.apache.maven.model.MailingList;
import org.apache.maven.model.Model;
import org.eclipse.aether.repository.RemoteRepository;

import io.quarkus.maven.dependency.ArtifactCoords;
import io.quarkus.sbom.PomMetadata;
import io.quarkus.sbom.PomMetadataResolver;

public interface EffectiveModelResolver {

    static EffectiveModelResolver of(MavenArtifactResolver resolver) {
        return new DefaultEffectiveModelResolver(resolver);
    }

    default Model resolveEffectiveModel(ArtifactCoords coords) {
        return resolveEffectiveModel(coords, List.of());
    }

    Model resolveEffectiveModel(ArtifactCoords coords, List<RemoteRepository> repos);

    /**
     * Adapts this resolver to the build-tool-neutral {@link PomMetadataResolver} consumed by SBOM
     * generation, which must not depend on the Maven model API.
     *
     * @return a resolver returning {@link PomMetadata} instead of a Maven {@code Model}
     */
    default PomMetadataResolver asPomMetadataResolver() {
        return coords -> toPomMetadata(resolveEffectiveModel(coords));
    }

    /**
     * Maps a Maven model to build-tool-neutral POM metadata.
     *
     * @param model the Maven model, possibly null
     * @return the mapped metadata, or null if {@code model} is null
     */
    static PomMetadata toPomMetadata(Model model) {
        if (model == null) {
            return null;
        }
        var distribution = model.getDistributionManagement();
        return new PomMetadata(
                model.getOrganization() == null ? null : model.getOrganization().getName(),
                model.getDescription(),
                toPomLicenses(model.getLicenses()),
                model.getUrl(),
                model.getCiManagement() == null ? null : model.getCiManagement().getUrl(),
                distribution == null ? null : distribution.getDownloadUrl(),
                distribution == null || distribution.getRepository() == null ? null
                        : distribution.getRepository().getUrl(),
                model.getIssueManagement() == null ? null : model.getIssueManagement().getUrl(),
                toMailingListUrls(model.getMailingLists()),
                model.getScm() == null ? null : model.getScm().getUrl());
    }

    private static List<PomMetadata.PomLicense> toPomLicenses(List<License> licenses) {
        if (licenses == null || licenses.isEmpty()) {
            return List.of();
        }
        var result = new ArrayList<PomMetadata.PomLicense>(licenses.size());
        for (License license : licenses) {
            result.add(new PomMetadata.PomLicense(license.getName(), license.getUrl()));
        }
        return result;
    }

    private static List<String> toMailingListUrls(List<MailingList> mailingLists) {
        if (mailingLists == null || mailingLists.isEmpty()) {
            return List.of();
        }
        var urls = new ArrayList<String>(mailingLists.size());
        for (MailingList list : mailingLists) {
            var url = list.getArchive();
            if (url == null) {
                url = list.getSubscribe();
            }
            // a mailing list may declare neither; the consumer only ever used a non-null URL
            if (url != null) {
                urls.add(url);
            }
        }
        return urls;
    }
}
