package io.turnbase.bundle.scan;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** Writes the published guidelines from the rule file, so the two always say the same. */
final class Guidelines {

  private static final Map<Outcome, String> MEANING =
      Map.of(
          Outcome.FAIL, "The upload is refused until this is fixed.",
          Outcome.REVIEW, "The upload is accepted, and a person looks at this before listing.",
          Outcome.INFO, "Advice only.");

  private static final String INTRO =
      """
      # Game guidelines

      <!-- Written from bundle-validator/src/main/resources/scan/rules.json. Do not edit by hand:
           java -jar turnbase-check.jar --guidelines > docs/game-guidelines.md -->

      Rules version %d. These are all the rules an uploaded game is checked against. The platform and the
      command below use the same code and the same rule file, so you see what the platform sees:

      ```
      java -jar turnbase-check.jar my-game.zip
      ```

      The command never runs your game. It ends with 0 when the game passed, 1 when something must be
      fixed, and 2 when it was called the wrong way.

      The rules are public on purpose. They catch mistakes and make games readable for reviewers. They
      are not what protects players: every game also runs in a sandbox of its own, without network or
      files.

      Before these rules, the bundle itself is checked: the archive, the manifest, the Java version, the
      entry class and whether the game's state can be saved. Those findings have names with dots, such as
      `bundle.paths.frontend`, and are described in
      [the bundle format](https://github.com/turnbase-platform/turnbase/blob/master/docs/specs/manifest/bundle-format.md).
      A bundle may be up to 64 MB, and 256 MB unpacked.

      """;

  private Guidelines() {}

  static String markdown(ScanRules rules) {
    StringBuilder out = new StringBuilder(INTRO.formatted(rules.version()));
    out.append("## Results\n\n| Result | Meaning |\n|---|---|\n");
    for (Outcome outcome : Outcome.values()) {
      out.append("| " + outcome + " | " + MEANING.get(outcome) + " |\n");
    }
    out.append("\n## All rules\n\n| Rule | Result | In one line |\n|---|---|---|\n");
    for (ScanRules.Rule rule : rules.rules()) {
      out.append("| [" + rule.id() + "](#" + rule.id().toLowerCase(Locale.ROOT) + ") | ");
      out.append(rule.result() + " | " + rule.title() + " |\n");
    }
    out.append('\n');
    for (ScanRules.Rule rule : rules.rules()) {
      out.append("### " + rule.id() + "\n\n**" + rule.title() + "** (" + rule.result() + ")\n\n");
      out.append(rule.why() + "\n\n");
      out.append("- Example: `" + rule.example() + "`\n");
      out.append("- What to do: " + rule.fix() + "\n\n");
    }
    lists(rules, out);
    out.append("## What no scan can decide\n\n");
    out.append("These are not allowed either. Reviewers and reports from players decide them:\n\n");
    rules.list("/notDecided").forEach(text -> out.append("- " + text + "\n"));
    return out.toString();
  }

  private static void lists(ScanRules rules, StringBuilder out) {
    out.append("## Java classes a backend may use\n\n");
    out.append("Your own classes inside the JAR, and everything in these packages except what ");
    out.append("TB-BE-002 and TB-BE-003 forbid:\n\n");
    out.append(code(rules.list("/backend/allowedPackages")) + ".\n\n");
    out.append("Also " + code(rules.list("/backend/allowedPackageTrees")) + " with all packages ");
    out.append("below it, and these classes: " + code(rules.list("/backend/allowedClasses")));
    out.append(". Not allowed: " + code(rules.list("/backend/excludedClasses")) + ".\n\n");
    out.append(
        "If a harmless class is missing, ask for it in an issue. The list changes in public.");
    out.append("\n\n## File types\n\n| Kind | Endings |\n|---|---|\n");
    for (String kind : List.of("images", "sounds", "fonts", "text", "other")) {
      out.append("| " + kind + " | " + code(rules.list("/files/" + kind)) + " |\n");
    }
    out.append("\nThe content must match the ending. Files without an ending may be named ");
    out.append(code(rules.list("/files/namesWithoutType")) + ".\n\n");
    out.append("## How minified code is measured\n\n");
    String shortNames = "/frontend/minified/";
    out.append("Comments and names after a dot do not count, and a text in quotes counts as two ");
    out.append("characters, however long it is. Files with less than ");
    out.append(
        number(rules, shortNames + "minCodeChars") + " characters of code are not measured. ");
    out.append("A script is minified when one of these is true:\n\n");
    out.append("- More than " + percent(rules, shortNames + "maxLongLineShare"));
    out.append(" of its code is on lines longer than ");
    out.append(number(rules, shortNames + "longLineChars") + " characters.\n");
    out.append("- In any stretch of " + number(rules, shortNames + "windowCodeChars"));
    out.append(" characters of code, at least " + percent(rules, shortNames + "maxShortNameShare"));
    out.append(" of the names have " + number(rules, shortNames + "shortNameChars"));
    out.append(
        " characters or fewer, with at least " + number(rules, shortNames + "minShortNames"));
    out.append(" different ones.\n\nFor a stylesheet only the first one counts.\n\n");
    out.append("With esbuild, leave out `--minify`. With Vite, set `build.minify` to `false`.\n\n");
  }

  private static String number(ScanRules rules, String pointer) {
    return String.valueOf(rules.at(pointer).intValue());
  }

  private static String percent(ScanRules rules, String pointer) {
    return Math.round(rules.at(pointer).doubleValue() * 100) + "%";
  }

  private static String code(List<String> names) {
    return names.stream().map(name -> "`" + name + "`").collect(Collectors.joining(", "));
  }
}
