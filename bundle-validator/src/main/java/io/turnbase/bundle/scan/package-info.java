/**
 * The content scan: the published rules every uploaded game is checked against ({@code
 * game-development-experience.md} FR-SCAN-008 to FR-SCAN-012). The rules live in one file, {@code
 * scan/rules.json}, which the platform, the {@code turnbase-check} command and the published
 * guidelines share. Like the validator, the scan only reads bytes and never runs a game's code.
 */
@NullMarked
package io.turnbase.bundle.scan;

import org.jspecify.annotations.NullMarked;
