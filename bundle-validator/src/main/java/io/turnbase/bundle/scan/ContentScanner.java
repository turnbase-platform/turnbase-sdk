package io.turnbase.bundle.scan;

import com.fasterxml.jackson.databind.JsonNode;
import io.turnbase.bundle.ArchiveEntry;
import io.turnbase.bundle.BundleValidator;

/**
 * Checks what is inside a valid bundle against the published rules. It reads and never runs
 * anything from the bundle. What it cannot see is why every game also runs in a sandbox of its own:
 * the scan is a filter, not the wall.
 */
public final class ContentScanner {

  private static final String MANIFEST = "manifest.json";

  private final ScanRules rules = ScanRules.load();
  private final FileScan fileScan = new FileScan(rules);
  private final BackendScan backendScan = new BackendScan(rules, fileScan);
  private final FrontendScan frontendScan = new FrontendScan(rules);

  /**
   * @param bundle a bundle {@link BundleValidator} found valid
   * @return everything the rules found
   */
  public ScanReport scan(BundleValidator.Bundle bundle) {
    Findings findings = new Findings(rules);
    scanManifest(bundle.manifest(), findings);
    for (ArchiveEntry entry : bundle.archive().entries()) {
      if (entry.directory() || entry.name().equals(MANIFEST)) {
        continue;
      }
      if (entry.name().equals(bundle.backendPath())) {
        backendScan.scan(entry, findings);
      } else if (fileScan.scan(entry, findings)) {
        frontendScan.scan(entry, findings);
      }
    }
    return new ScanReport(rules.version(), findings.all());
  }

  private static void scanManifest(JsonNode manifest, Findings findings) {
    require(manifest, "ageRating", "TB-MF-001", findings);
    require(manifest, "contentWarnings", "TB-MF-002", findings);
    require(manifest, "license", "TB-MF-003", findings);
    require(manifest, "assetCredits", "TB-MF-004", findings);
  }

  private static void require(JsonNode manifest, String key, String rule, Findings findings) {
    if (!manifest.has(key)) {
      findings.add(rule, MANIFEST, "\"" + key + "\" is missing.");
    }
  }
}
