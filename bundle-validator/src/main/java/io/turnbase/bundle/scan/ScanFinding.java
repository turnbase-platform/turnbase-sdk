package io.turnbase.bundle.scan;

/**
 * One place where a bundle breaks a published rule.
 *
 * @param rule the rule number, for example {@code TB-BE-001}
 * @param outcome what the finding means for the game
 * @param file the file in the bundle, with a line number where one is known
 * @param reason what was found there
 * @param fix what the developer can do about it
 */
public record ScanFinding(String rule, Outcome outcome, String file, String reason, String fix) {}
