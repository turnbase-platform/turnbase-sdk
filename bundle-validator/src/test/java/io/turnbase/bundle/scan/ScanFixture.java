package io.turnbase.bundle.scan;

import static java.nio.charset.StandardCharsets.UTF_8;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.turnbase.bundle.ArchiveEntry;
import io.turnbase.bundle.ArchiveReadResult;
import io.turnbase.bundle.BundleValidator;
import io.turnbase.bundle.TestJavaCompiler;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** An honest game that a test changes in one place before it is scanned. */
final class ScanFixture {

  static final String BACKEND = "backend/game.jar";

  private final Map<String, String> sources = new LinkedHashMap<>();
  private final Map<String, byte[]> jarFiles = new LinkedHashMap<>();
  private final Map<String, byte[]> files = new LinkedHashMap<>();
  final ObjectNode manifest = new ObjectMapper().createObjectNode();

  ScanFixture() {
    java("com.example.Game", "package com.example; public final class Game {}");
    file("frontend/main.js", "export function start(root) { root.textContent = 'Hello'; }\n");
    manifest.put("title", "Example").put("ageRating", 3).put("license", "Apache-2.0");
    manifest.putArray("contentWarnings");
    manifest.putArray("assetCredits");
  }

  /** Adds one Java class to the backend. */
  ScanFixture java(String name, String source) {
    sources.put(name, source);
    return this;
  }

  /** Adds a class {@code com.example.Part} with this body to the backend. */
  ScanFixture part(String body) {
    return java("com.example.Part", "package com.example; class Part {" + body + "}");
  }

  /** Adds a file to the backend JAR as it is. */
  ScanFixture jarFile(String name, byte[] content) {
    jarFiles.put(name, content);
    return this;
  }

  ScanFixture jarFile(String name, String content) {
    return jarFile(name, content.getBytes(UTF_8));
  }

  ScanFixture file(String name, byte[] content) {
    files.put(name, content);
    return this;
  }

  ScanFixture file(String name, String content) {
    return file(name, content.getBytes(UTF_8));
  }

  /** Replaces the frontend's only script. */
  ScanFixture script(String source) {
    return file("frontend/main.js", source);
  }

  ScanReport scan() {
    Map<String, byte[]> jar = new LinkedHashMap<>();
    TestJavaCompiler.compile(true, sources)
        .forEach((name, bytes) -> jar.put(name + ".class", bytes));
    jar.putAll(jarFiles);
    List<ArchiveEntry> entries = new ArrayList<>();
    entries.add(entry("manifest.json", manifest.toString().getBytes(UTF_8)));
    entries.add(entry(BACKEND, zip(jar)));
    files.forEach((name, bytes) -> entries.add(entry(name, bytes)));
    return new ContentScanner()
        .scan(
            new BundleValidator.Bundle(
                new ArchiveReadResult(List.of(), entries),
                manifest,
                manifest.toString(),
                BACKEND,
                "0.1.0",
                null));
  }

  private static ArchiveEntry entry(String name, byte[] data) {
    return new ArchiveEntry(name, false, data.length, data);
  }

  static byte[] zip(Map<String, byte[]> entries) {
    ByteArrayOutputStream buffer = new ByteArrayOutputStream();
    try (ZipOutputStream out = new ZipOutputStream(buffer, UTF_8)) {
      for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
        out.putNextEntry(new ZipEntry(entry.getKey()));
        out.write(entry.getValue());
        out.closeEntry();
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return buffer.toByteArray();
  }
}
