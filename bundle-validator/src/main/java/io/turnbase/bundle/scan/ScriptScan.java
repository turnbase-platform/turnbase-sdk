package io.turnbase.bundle.scan;

import io.turnbase.bundle.scan.JsTokens.Type;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** The rules about one JavaScript file or one script in a page. */
final class ScriptScan {

  /** A tag that loads a script or a page. Attributes are cut off, so a long file stays cheap. */
  static final Pattern LOADING_TAG =
      Pattern.compile(
          "<(?:script|iframe|frame|embed|object)\\s[^<>]{0,2000}?\\b(?:src|data)\\s{0,9}=\\s{0,9}"
              + "[\"']?\\s{0,9}((?:https?:)?//[^\\s\"'<>]{1,2000})",
          Pattern.CASE_INSENSITIVE);

  private static final Set<String> WORKERS = Set.of("Worker", "SharedWorker");
  private static final Set<String> LOADING_ELEMENTS = Set.of("script", "iframe");
  private static final Set<String> TIMERS = Set.of("setTimeout", "setInterval");
  private static final Set<String> GLOBALS =
      Set.of("window", "globalThis", "self", "top", "parent");

  /** How far after an element's name its address is looked for. */
  private static final int ATTRIBUTE_TOKENS = 80;

  private final OutsideAddress addresses;
  private final MinifiedCheck minified;
  private final HiddenLogic hidden;
  private final KnownLibraries libraries;
  private final int maxScriptBytes;
  private final Set<String> runsText;
  private final List<String> watchedNames;

  ScriptScan(ScanRules rules, OutsideAddress addresses, MinifiedCheck minified) {
    this.addresses = addresses;
    this.minified = minified;
    hidden = new HiddenLogic(rules);
    libraries = new KnownLibraries(rules);
    maxScriptBytes = rules.at("/frontend/maxScriptBytes").intValue();
    runsText = rules.set("/frontend/runsText");
    watchedNames = rules.list("/frontend/watchedNames");
  }

  void scan(String file, @Nullable String source, int firstLine, Findings findings) {
    if (source == null) {
      findings.add("TB-FE-009", file, "The script is not UTF-8 text.");
      return;
    }
    libraries.scanScript(file, source, findings);
    if (source.length() > maxScriptBytes) {
      findings.add(
          "TB-FE-009",
          file,
          "The script is larger than " + maxScriptBytes / (1024 * 1024) + " MB.");
      return;
    }
    JsTokens tokens;
    try {
      tokens = JsTokens.read(source);
    } catch (JsTokens.UnreadableException e) {
      findings.add(
          "TB-FE-009",
          file + ":" + (firstLine + e.line() - 1),
          "The script cannot be read: " + e.getMessage() + ".");
      return;
    }
    new Script(file, tokens, firstLine, findings).scan();
    String reason = minified.check(tokens);
    if (reason != null) {
      findings.add("TB-FE-004", file, reason);
    }
    hidden.scan(file, tokens, firstLine, findings);
  }

  /** One script that was read. */
  private final class Script {
    private final String file;
    private final JsTokens tokens;
    private final int firstLine;
    private final Findings findings;
    private final Set<Integer> loaded = new HashSet<>();

    Script(String file, JsTokens tokens, int firstLine, Findings findings) {
      this.file = file;
      this.tokens = tokens;
      this.firstLine = firstLine;
      this.findings = findings;
    }

    void scan() {
      for (int i = 0; i < tokens.size(); i++) {
        if (tokens.type(i) == Type.NAME) {
          name(i, tokens.text(i));
        } else if (tokens.type(i) == Type.TEXT) {
          text(i, tokens.text(i));
        }
      }
      for (int i = 0; i < tokens.size(); i++) {
        if (tokens.type(i) == Type.TEXT && !loaded.contains(i)) {
          String address = addresses.in(tokens.text(i));
          if (address != null) {
            add("TB-FE-002", i, "The address " + address + " is outside the bundle.");
          }
        }
      }
    }

    private void name(int i, String name) {
      boolean member = tokens.isSign(i - 1, '.');
      boolean call = tokens.isSign(i + 1, '(');
      if (!member && name.equals("import")) {
        load(call ? i + 2 : i + 1);
      } else if (!member && name.equals("from")) {
        load(i + 1);
      } else if (name.equals("importScripts") || WORKERS.contains(name)) {
        for (int at = i + 2; call && at < i + 9 && !tokens.isSign(at, ')'); at++) {
          load(at);
        }
      }
      if (runsText.contains(name) && isGlobal(i)) {
        runsText(i, name, call);
      } else if (TIMERS.contains(name) && call && isText(i + 2)) {
        add("TB-FE-003", i, name + " with a text runs it as code.");
      } else if (name.equals("constructor") && member && call && isText(i + 2)) {
        add("TB-FE-003", i, "constructor with a text runs it as code.");
      }
      if (name.equals("WebAssembly") && isGlobal(i)) {
        add("TB-FE-006", i, "The script uses WebAssembly.");
      }
      for (String watched : watchedNames) {
        if (matches(i, name, watched)) {
          add("TB-FE-005", i, "The script uses " + watched + ".");
        }
      }
    }

    /** Text about eval is common; its name standing alone as a value is not. */
    private void runsText(int i, String name, boolean call) {
      boolean key = tokens.isSign(i + 1, ':') && !tokens.isSign(i - 1, '?');
      if (name.equals("Function") ? call : !key) {
        add("TB-FE-003", i, name + " runs text as code.");
      }
    }

    private void text(int i, String text) {
      boolean inBrackets = tokens.isSign(i - 1, '[') && tokens.isSign(i + 1, ']');
      if (inBrackets
          && (runsText.contains(text)
              || text.equals("constructor") && tokens.isSign(i + 2, '(') && isText(i + 3))) {
        add("TB-FE-003", i, text + " runs text as code.");
      }
      if (LOADING_ELEMENTS.contains(text) && tokens.isSign(i + 1, ',')) {
        for (int at = i + 2; at < i + ATTRIBUTE_TOKENS && !tokens.isSign(at, ')'); at++) {
          if (isSource(at) && tokens.isSign(at + 1, ':')) {
            load(at + 2);
          }
        }
      }
      Matcher tag = LOADING_TAG.matcher(text);
      if (tag.find()) {
        loaded.add(i);
        add("TB-FE-001", i, "A script or frame is loaded from " + tag.group(1) + ".");
      }
    }

    private boolean isSource(int i) {
      return tokens.is(i, Type.NAME, "src") || tokens.is(i, Type.TEXT, "src");
    }

    /** Reports the text at this place if it is an address a script or frame is loaded from. */
    private void load(int i) {
      if (!isText(i) || loaded.contains(i)) {
        return;
      }
      String address = addresses.in(tokens.text(i));
      if (address != null) {
        loaded.add(i);
        add("TB-FE-001", i, "A script or frame is loaded from " + address + ".");
      }
    }

    private boolean isText(int i) {
      return i < tokens.size() && tokens.type(i) == Type.TEXT;
    }

    /** Whether a name means the browser's own, and not a member of something of the game. */
    private boolean isGlobal(int i) {
      return !tokens.isSign(i - 1, '.')
          || i >= 2 && tokens.type(i - 2) == Type.NAME && GLOBALS.contains(tokens.text(i - 2));
    }

    private boolean matches(int i, String name, String watched) {
      int dot = watched.indexOf('.');
      return dot < 0
          ? name.equals(watched) && isGlobal(i)
          : watched.endsWith("." + name)
              && tokens.isSign(i - 1, '.')
              && tokens.is(i - 2, Type.NAME, watched.substring(0, dot));
    }

    private void add(String rule, int i, String reason) {
      findings.add(rule, file + ":" + (firstLine + tokens.line(i) - 1), reason);
    }
  }
}
