package io.turnbase.bundle.scan;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** The short list of libraries with a published security hole that ships with the rules. */
final class KnownLibraries {

  private record Library(
      String name,
      @Nullable Pattern pattern,
      @Nullable String maven,
      String safeFrom,
      String advisory) {}

  private final List<Library> libraries = new ArrayList<>();

  KnownLibraries(ScanRules rules) {
    for (JsonNode node : rules.at("/libraries")) {
      String pattern = node.path("pattern").textValue();
      libraries.add(
          new Library(
              node.path("name").asText(),
              pattern == null ? null : Pattern.compile(pattern),
              node.path("maven").textValue(),
              node.path("safeFrom").asText(),
              node.path("advisory").asText()));
    }
  }

  void scanScript(String file, String source, Findings findings) {
    for (Library library : libraries) {
      if (library.pattern() == null) {
        continue;
      }
      Matcher matcher = library.pattern().matcher(source);
      while (matcher.find()) {
        check(library, matcher.group(1), file, findings);
      }
    }
  }

  void scanMaven(String file, String coordinates, String version, Findings findings) {
    for (Library library : libraries) {
      if (coordinates.equals(library.maven())) {
        check(library, version, file, findings);
      }
    }
  }

  private static void check(Library library, String version, String file, Findings findings) {
    if (isOlder(version, library.safeFrom())) {
      findings.add(
          "TB-LB-001",
          file,
          "%s %s has a known hole (%s). Use %s or later."
              .formatted(library.name(), version, library.advisory(), library.safeFrom()));
    }
  }

  private static boolean isOlder(String version, String safeFrom) {
    String[] found = version.split("[.-]", -1);
    String[] safe = safeFrom.split("[.-]", -1);
    for (int i = 0; i < safe.length; i++) {
      int difference = number(i < found.length ? found[i] : "0") - number(safe[i]);
      if (difference != 0) {
        return difference < 0;
      }
    }
    return false;
  }

  private static int number(String part) {
    return part.matches("\\d{1,8}") ? Integer.parseInt(part) : 0;
  }
}
