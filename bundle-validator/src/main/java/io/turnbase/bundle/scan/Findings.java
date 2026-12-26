package io.turnbase.bundle.scan;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Collects what the scan finds. Names and texts come from a bundle nobody trusts, so they are cut
 * and cleaned here, and one rule can only fill a limited part of the report.
 */
final class Findings {

  private static final int MAX_PER_RULE = 20;
  private static final int MAX_CHARS = 240;

  private final ScanRules rules;
  private final Map<String, Set<ScanFinding>> byRule = new HashMap<>();
  private final Map<String, Integer> left = new HashMap<>();

  Findings(ScanRules rules) {
    this.rules = rules;
  }

  void add(String id, String file, String reason) {
    ScanRules.Rule rule = rules.rule(id);
    Set<ScanFinding> found = byRule.computeIfAbsent(id, key -> new LinkedHashSet<>());
    ScanFinding finding =
        new ScanFinding(id, rule.result(), clean(file), clean(reason), rule.fix());
    if (found.contains(finding)) {
      return;
    }
    if (found.size() < MAX_PER_RULE) {
      found.add(finding);
    } else {
      left.merge(id, 1, Integer::sum);
    }
  }

  List<ScanFinding> all() {
    List<ScanFinding> all = new ArrayList<>();
    for (Outcome outcome : Outcome.values()) {
      for (ScanRules.Rule rule : rules.rules()) {
        if (rule.result() != outcome) {
          continue;
        }
        all.addAll(byRule.getOrDefault(rule.id(), Set.of()));
        int more = left.getOrDefault(rule.id(), 0);
        if (more > 0) {
          all.add(
              new ScanFinding(
                  rule.id(),
                  outcome,
                  "the bundle",
                  "The same in " + more + " more places.",
                  rule.fix()));
        }
      }
    }
    return all;
  }

  private static String clean(String text) {
    String cut = text.length() > MAX_CHARS ? text.substring(0, MAX_CHARS) + "..." : text;
    return ScanText.printable(cut);
  }
}
