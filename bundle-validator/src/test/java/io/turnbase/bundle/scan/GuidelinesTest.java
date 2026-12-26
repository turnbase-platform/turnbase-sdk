package io.turnbase.bundle.scan;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class GuidelinesTest {

  private final ScanRules rules = ScanRules.load();
  private final String text = Guidelines.markdown(rules);

  @Test
  void thePublishedFileIsTheOneTheRulesGive() throws IOException {
    assertThat(Files.readString(Path.of("../docs/game-guidelines.md")))
        .as("write it again: java -jar turnbase-check.jar --guidelines > docs/game-guidelines.md")
        .isEqualTo(text);
  }

  @Test
  void everyRuleHasASectionItsLinkLeadsTo() {
    assertThat(rules.rules()).isNotEmpty();
    for (ScanRules.Rule rule : rules.rules()) {
      assertThat(text)
          .contains("\n### " + rule.id() + "\n")
          .contains(rule.title())
          .contains(rule.why())
          .contains(rule.fix())
          .contains(rule.example());
      assertThat(rules.link(rule.id()))
          .endsWith("#" + rule.id().toLowerCase(java.util.Locale.ROOT));
    }
  }

  @Test
  void whatNoScanCanDecideIsListed() {
    assertThat(rules.list("/notDecided"))
        .isNotEmpty()
        .allSatisfy(t -> assertThat(text).contains(t));
  }

  @Test
  void theListsAndTheFormulaArePublished() {
    assertThat(rules.list("/backend/allowedPackages"))
        .allSatisfy(name -> assertThat(text).contains("`" + name + "`"));
    assertThat(rules.list("/files/images"))
        .allSatisfy(t -> assertThat(text).contains("`" + t + "`"));
    assertThat(text).contains("60%").contains("50 different").contains("300 characters");
  }
}
