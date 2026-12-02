package io.quarkus.sbom;

import java.util.List;

/**
 * Metadata about a software component read from its POM, in a build-tool-neutral form.
 * <p>
 * This exists so that SBOM generation can consume effective POM information without depending on
 * the Maven model API. It deliberately mirrors the POM element names rather than the shape of the
 * SBOM output, because mapping a URL to an SBOM external reference type depends on the target SBOM
 * schema version, which is known only to the generator.
 * <p>
 * Every value is optional and may be null, or empty in the case of the lists.
 *
 * @param publisher the publishing organization, or null
 * @param description the component description, or null
 * @param licenses the declared licenses, never null
 * @param url the project URL, or null
 * @param ciManagementUrl the continuous integration system URL, or null
 * @param distributionDownloadUrl the distribution download URL, or null
 * @param distributionRepositoryUrl the distribution repository URL, or null
 * @param issueManagementUrl the issue tracker URL, or null
 * @param mailingListUrls the mailing list URLs, never null
 * @param scmUrl the source control URL, or null
 */
public record PomMetadata(
        String publisher,
        String description,
        List<PomLicense> licenses,
        String url,
        String ciManagementUrl,
        String distributionDownloadUrl,
        String distributionRepositoryUrl,
        String issueManagementUrl,
        List<String> mailingListUrls,
        String scmUrl) {

    public PomMetadata {
        licenses = licenses == null ? List.of() : List.copyOf(licenses);
        mailingListUrls = mailingListUrls == null ? List.of() : List.copyOf(mailingListUrls);
    }

    /**
     * A license as declared in a POM.
     * <p>
     * Unlike {@link LicenseInfo}, the name is allowed to be null, because a POM may declare a
     * license by URL alone.
     *
     * @param name the license name, or null
     * @param url the license URL, or null
     */
    public record PomLicense(String name, String url) {
    }
}
