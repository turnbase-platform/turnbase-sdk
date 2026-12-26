package io.turnbase.bundle.scan;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The published rules: one file, {@code scan/rules.json}, that the scan reads and the guidelines
 * are written from, so neither can say something the other does not.
 */
public final class ScanRules {

  /**
   * One rule as the guidelines show it.
   *
   * @param id the rule number
   * @param result what a finding means for the game
   * @param title the rule in one line
   * @param why the reason for the rule
   * @param fix what to do about a finding
   * @param example something the rule finds
   */
  public record Rule(
      String id, Outcome result, String title, String why, String fix, String example) {}

  private static final String RESOURCE = "/scan/rules.json";

  private final JsonNode root;
  private final Map<String, Rule> rules = new LinkedHashMap<>();

  private ScanRules(JsonNode root) {
    this.root = root;
    for (JsonNode node : root.path("rules")) {
      Rule rule =
          new Rule(
              text(node, "id"),
              Outcome.valueOf(text(node, "result")),
              text(node, "title"),
              text(node, "why"),
              text(node, "fix"),
              text(node, "example"));
      rules.put(rule.id(), rule);
    }
  }

  /**
   * @return the rules shipped in this library
   */
  public static ScanRules load() {
    try (InputStream in = ScanRules.class.getResourceAsStream(RESOURCE)) {
      if (in == null) {
        throw new IllegalStateException(RESOURCE + " is missing from the library");
      }
      return new ScanRules(new ObjectMapper().readTree(in));
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * @return the version of the rule file
   */
  public int version() {
    return at("/version").intValue();
  }

  /**
   * @return every rule, in the order the guidelines show them
   */
  public List<Rule> rules() {
    return List.copyOf(rules.values());
  }

  /**
   * @param id a rule number
   * @return the address of that rule in the published guidelines
   */
  public String link(String id) {
    return at("/guidelines").textValue() + "#" + id.toLowerCase(Locale.ROOT);
  }

  Rule rule(String id) {
    Rule rule = rules.get(id);
    if (rule == null) {
      throw new IllegalStateException("No rule " + id);
    }
    return rule;
  }

  JsonNode at(String pointer) {
    JsonNode node = root.at(pointer);
    if (node.isMissingNode()) {
      throw new IllegalStateException(RESOURCE + " has no " + pointer);
    }
    return node;
  }

  List<String> list(String pointer) {
    List<String> values = new ArrayList<>();
    at(pointer).forEach(value -> values.add(value.textValue()));
    return List.copyOf(values);
  }

  Set<String> set(String pointer) {
    return Set.copyOf(list(pointer));
  }

  private static String text(JsonNode node, String field) {
    String value = node.path(field).textValue();
    if (value == null) {
      throw new IllegalStateException("A rule has no " + field);
    }
    return value;
  }
}
