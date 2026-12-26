package io.turnbase.bundle.scan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class JsTokensTest {

  private static List<String> read(String source) throws JsTokens.UnreadableException {
    JsTokens tokens = JsTokens.read(source);
    List<String> out = new ArrayList<>();
    for (int i = 0; i < tokens.size(); i++) {
      out.add(tokens.type(i) + ":" + tokens.text(i));
    }
    return out;
  }

  @Test
  void splitsNamesNumbersTextAndSigns() throws Exception {
    assertThat(read("const a1 = 0x1f + 'x\\'y'; // eval()\n/* eval() */ $b.c"))
        .containsExactly(
            "NAME:const",
            "NAME:a1",
            "SIGN:=",
            "NUMBER:0x1f",
            "SIGN:+",
            "TEXT:x'y",
            "SIGN:;",
            "NAME:$b",
            "SIGN:.",
            "NAME:c");
  }

  @Test
  void decodesEscapesInNamesAndText() throws Exception {
    assertThat(read("\\u0065val('\\x68\\u{69}\\n')"))
        .containsExactly("NAME:eval", "SIGN:(", "TEXT:hi\n", "SIGN:)");
  }

  @Test
  void readsTemplatesWithCodeInside() throws Exception {
    assertThat(read("`a${ `b${c}` + {d:1}.d }e`;f"))
        .containsExactly(
            "TEXT:a",
            "TEXT:b",
            "NAME:c",
            "TEXT:",
            "SIGN:+",
            "SIGN:{",
            "NAME:d",
            "SIGN::",
            "NUMBER:1",
            "SIGN:}",
            "SIGN:.",
            "NAME:d",
            "TEXT:e",
            "SIGN:;",
            "NAME:f");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "x = /[/'\"]/g",
        "return /'/",
        "if (a) /'/.test(b)",
        "{} /'/.test(b)",
        "(/'/)",
        "a => { b() }\n/'/.test(c)",
        "typeof /`/"
      })
  void aSlashStartsAPatternWhereAValueIsExpected(String source) throws Exception {
    assertThat(read(source)).anyMatch(token -> token.startsWith("PATTERN:"));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"a / b / c", "(a) / b / c", "a[0] / b / c", "x = {} / b / c", "a++ / b / c"})
  void aSlashDividesAfterAValue(String source) throws Exception {
    assertThat(read(source)).noneMatch(token -> token.startsWith("PATTERN:"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"'open", "`open ${a", "/* open", "a = /open", "a # b \u0001"})
  void whatIsNotJavaScriptIsUnreadableAndNeverCrashes(String source) {
    assertThatThrownBy(() -> JsTokens.read(source))
        .isInstanceOf(JsTokens.UnreadableException.class);
  }

  @Test
  void deepNestingNeitherCrashesNorTakesLong() {
    String deep = "`${".repeat(300_000) + "}`".repeat(300_000) + "([{".repeat(300_000);
    Assertions.assertTimeoutPreemptively(Duration.ofSeconds(10), () -> JsTokens.read(deep));
  }

  @Test
  void knowsTheLineOfAToken() throws Exception {
    JsTokens tokens = JsTokens.read("a\nb\n\nc");
    assertThat(tokens.line(2)).isEqualTo(4);
  }
}
