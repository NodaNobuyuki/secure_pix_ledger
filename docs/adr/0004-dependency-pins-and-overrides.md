# ADR-0004: Pin tool versions and override vulnerable managed dependencies

- **Status:** Accepted
- **Date:** 2026-10-13

## Context

Spring Boot manages most dependency versions through its parent POM. That is usually what we
want, but two situations came up during bootstrap:

1. **Tomcat CVEs.** Boot 4.1.1 manages Tomcat 11.0.24, which is affected by several critical
   CVEs (CVSS 9.1–9.8, including CVE-2026-65637 and CVE-2026-65905) fixed in 11.0.25.
   The Dependency-Check gate (ADR-0003) failed the build, correctly.
2. **Formatter incompatibility.** google-java-format 1.37.x breaks Spotless 3.10.4 through a
   reflection API mismatch, so letting the formatter float would break `./mvnw verify`.

## Decision

- **Override Tomcat:** set `<tomcat.version>11.0.26</tomcat.version>` in `pom.xml`. The property
  is Boot's own version knob, so every Tomcat artifact moves together.
- **Pin the formatter:** `google-java-format` is fixed at **1.36.1**, the version Spotless 3.10.4
  is tested with.
- All quality and security plugins (Spotless, SpotBugs, FindSecBugs, Dependency-Check) are
  pinned through `pom.xml` properties, each with a comment when the pin has a reason.
- *Note (2026-10-29): Swagger UI's DOMPurify is suppressed, not overridden.* springdoc 3.1.1
  brings the `swagger-ui` 5.32.14 webjar, which bundles DOMPurify 3.4.13. Dependency-Check
  reports five CVEs against it (CVE-2026-116803 and -116804 at CVSS 10), all fixed in DOMPurify
  3.4.17. An override can't help: the newest webjar, 5.34.0, still bundles 3.4.16. Unlike the
  Tomcat case, the code is not reachable here. Each CVE needs a DOMPurify mode Swagger UI never
  uses (`IN_PLACE`, `SAFE_FOR_TEMPLATES`, XHTML parsing, or a hook that removes nodes), and it
  only sanitizes text from our own OpenAPI document. So `dependency-check-suppressions.xml`
  suppresses them **until 2026-11-28**, for that exact DOMPurify version only.
- *Note (2026-12-14): the DOMPurify suppression is replaced by an override.* It expired on
  2026-11-28 and the gate failed again, now also with CVE-2026-144292 and CVE-2026-140391. The
  `swagger-ui` 5.36.0 webjar bundles DOMPurify 3.4.17, so `pom.xml` overrides the webjar through
  a `swagger-ui.version` property and a `<dependencyManagement>` entry (Boot does not manage it),
  and the suppression is deleted. springdoc 3.3.0 would bring 5.36.0 itself, but it targets
  Boot 4.2 and swagger-core 3.0, a larger upgrade than a security fix should carry.
  The jar swap alone breaks the UI: springdoc builds asset paths from the version it was
  released with (`springdoc.swagger-ui.version=5.32.14` in its own `springdoc.config.properties`),
  so `swagger-ui-bundle.js` returned 404. `application.properties` therefore sets
  `springdoc.swagger-ui.version=@swagger-ui.version@`, filled in from `pom.xml` by Boot's resource
  filtering. `OpenApiDocsTests` checks that the UI's assets resolve from the overridden webjar.
- *Note (2026-12-14, later): two newer CVEs are suppressed for DOMPurify 3.4.17.* After the
  override, the gate still failed on CVE-2026-144292 (CVSS 10 in the scanner, 7.6 CVSS 4.0 at
  NVD; fixed in DOMPurify 3.5.0) and CVE-2026-140391 (fixed in 3.4.18). No `swagger-ui` release
  bundles either fix: 5.36.0 is the newest and still ships 3.4.17. Both need `sanitize()` with
  `SAFE_FOR_TEMPLATES` and output that a template engine (Vue, AngularJS) compiles. The 5.36.0
  bundle has a single `sanitize()` call, without that option and with `<form>` forbidden (both
  exploits nest form elements), and React renders the result. So these two CVEs are suppressed
  **until 2027-01-14**, for DOMPurify 3.4.17 only, as the 2026-10-29 note did for 3.4.13.

## Alternatives considered

- **Suppress the Tomcat CVEs:** the vulnerable code runs in our process on every request; there is
  no argument for "does not apply".
- **Wait for a Boot release:** leaves a known critical vulnerability in place.
- **Upgrade Spotless instead of pinning the formatter:** no compatible Spotless release was
  available at the time.

## Consequences

- Overrides are debt: Boot no longer guarantees that this Tomcat version was tested with it.
  **Remove the `tomcat.version` override as soon as a Boot release manages Tomcat ≥ 11.0.25.**
- Revisit the google-java-format pin when Spotless is upgraded.
- **Remove the `swagger-ui.version` override once we move to a springdoc release that brings a
  webjar with DOMPurify ≥ 3.4.17** (3.3.0 or later, with the Boot 4.2 upgrade). Phase 2 Step 9
  also limits Swagger UI to the `dev` profile.
- **Drop the DOMPurify 3.4.17 suppression once a `swagger-ui` webjar bundles DOMPurify ≥ 3.5.0**
  (move the override to it). If none exists by 2027-01-14, the gate fails again and the risk is
  re-reviewed.
- Builds are reproducible: the same commit resolves the same tool versions.
