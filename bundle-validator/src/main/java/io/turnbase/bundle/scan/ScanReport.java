package io.turnbase.bundle.scan;

import java.util.List;

/**
 * The result of one content scan.
 *
 * @param rulesVersion the version of the rule file that was used
 * @param findings everything found, the ones that refuse the bundle first
 */
public record ScanReport(int rulesVersion, List<ScanFinding> findings) {

  /** Copies the list, so a report never changes. */
  public ScanReport {
    findings = List.copyOf(findings);
  }

  /**
   * @return {@code true} when nothing found refuses the bundle
   */
  public boolean passed() {
    return findings.stream().noneMatch(f -> f.outcome() == Outcome.FAIL);
  }

  /**
   * @param outcome the kind of finding to count
   * @return how many findings of that kind there are
   */
  public long count(Outcome outcome) {
    return findings.stream().filter(f -> f.outcome() == outcome).count();
  }
}
