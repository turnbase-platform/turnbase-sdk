package io.turnbase.bundle.scan;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import io.turnbase.bundle.TestJavaCompiler;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/** Every rule has something it finds and honest look-alikes it leaves alone. */
class ContentScannerTest {

  private record Case(String rule, String what, Consumer<ScanFixture> change) {
    @Override
    public String toString() {
      return rule + " " + what;
    }
  }

  private static final List<Case> HITS = new ArrayList<>();
  private static final List<Case> HONEST = new ArrayList<>();

  private static void hit(String rule, String what, Consumer<ScanFixture> change) {
    HITS.add(new Case(rule, what, change));
  }

  private static void honest(String rule, String what, Consumer<ScanFixture> change) {
    HONEST.add(new Case(rule, what, change));
  }

  static {
    backend();
    frontend();
    filesAndManifest();
  }

  private static void backend() {
    hit(
        "TB-BE-001",
        "network",
        f -> f.part("void load() throws Exception { new java.net.Socket(\"x\", 1); }"));
    hit("TB-BE-001", "file field", f -> f.part("java.io.File file;"));
    hit("TB-BE-001", "file in an array type", f -> f.part("Object o = new java.io.File[0];"));
    hit("TB-BE-001", "class literal", f -> f.part("Object o = java.net.URL.class;"));
    hit(
        "TB-BE-001",
        "caught exception",
        f ->
            f.part(
                "void a() { try { b(); } catch (java.net.SocketException e) { } }"
                    + " void b() throws java.net.SocketException { }"));
    hit(
        "TB-BE-001",
        "method reference",
        f -> f.part("java.util.function.IntFunction<Object> f = java.net.InetSocketAddress::new;"));
    hit(
        "TB-BE-001",
        "superclass",
        f ->
            f.java(
                "com.example.Out",
                "package com.example; abstract class Out extends java.io.OutputStream {}"));
    hit(
        "TB-BE-001",
        "formatter that writes files",
        f -> f.part("void a() throws Exception { new java.util.Formatter(\"/tmp/x\"); }"));
    hit(
        "TB-BE-001",
        "only in a class for a newer Java",
        f ->
            f.jarFile(
                "META-INF/versions/17/com/example/Game.class",
                compile(
                    "com.example.Game",
                    "package com.example; public final class Game { java.net.URL u; }")));
    honest(
        "TB-BE-001",
        "collections, streams, records, text and numbers",
        f ->
            f.part(
                """
                record Move(int x, java.util.List<String> names) {}
                enum Suit { RED, BLACK }
                sealed interface Shape permits Circle, Box {}
                record Circle(int r) implements Shape {}
                record Box(int w) implements Shape {}
                int area(Shape s) { return switch (s) { case Circle c -> c.r(); case Box b -> b.w(); }; }
                int suit(Suit s) { return switch (s) { case RED -> 1; case BLACK -> 2; }; }
                String text(java.util.Map<String, Integer> m) {
                  try {
                    return m.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue())
                        .sorted().collect(java.util.stream.Collectors.joining(","))
                        + String.format("%d", 3) + new java.math.BigDecimal("1.5")
                        + java.util.regex.Pattern.compile("a+").matcher("aa").matches();
                  } catch (IllegalStateException e) { throw new java.io.UncheckedIOException(new java.io.IOException(e)); }
                }
                """));
    honest(
        "TB-BE-001",
        "a library inside the JAR",
        f ->
            f.java("org.lib.Socket", "package org.lib; public class Socket {}")
                .part("org.lib.Socket s = new org.lib.Socket();"));

    hit("TB-BE-002", "thread", f -> f.part("void a() { new Thread(() -> {}).start(); }"));
    hit("TB-BE-002", "environment", f -> f.part("String a() { return System.getenv(\"X\"); }"));
    hit("TB-BE-002", "exit", f -> f.part("void a() { System.exit(0); }"));
    hit("TB-BE-002", "property", f -> f.part("Object a() { return Integer.getInteger(\"x\"); }"));
    hit("TB-BE-002", "process", f -> f.part("Object a = Runtime.getRuntime();"));
    hit(
        "TB-BE-002",
        "property through a method reference",
        f -> f.part("java.util.function.Function<String, Integer> f = Integer::getInteger;"));
    honest(
        "TB-BE-002",
        "own classes with such names",
        f ->
            f.java("com.example.Thread", "package com.example; class Thread { void start() {} }")
                .part(
                    "void a(int[] x) { new Thread().start(); System.arraycopy(x, 0, x, 1, 1); }"));

    hit(
        "TB-BE-003",
        "class by name",
        f -> f.part("Object a() throws Exception { return Class.forName(\"x\"); }"));
    hit("TB-BE-003", "reflection type", f -> f.part("java.lang.reflect.Method m;"));
    hit(
        "TB-BE-003",
        "method handles",
        f -> f.part("Object a() { return java.lang.invoke.MethodHandles.lookup(); }"));
    honest(
        "TB-BE-003",
        "names of classes and enums",
        f ->
            f.part(
                "enum E { A } Object a() { return getClass().getSimpleName() + E.valueOf(\"A\")"
                    + " + E.class.getEnumConstants().length; }"));

    hit(
        "TB-BE-004",
        "own bootstrap method",
        f -> f.jarFile("com/example/Dyn.class", dynamicCall("com/example/Dyn")));
    honest(
        "TB-BE-004",
        "lambdas and joined strings",
        f -> f.part("Runnable a(int x) { return () -> { String s = \"a\" + x; }; }"));

    hit("TB-BE-005", "native method", f -> f.part("native int fast(int x);"));
    honest(
        "TB-BE-005", "a name with native in it", f -> f.part("int nativeSpeaker() { return 1; }"));

    hit(
        "TB-BE-006",
        "class path",
        f ->
            f.jarFile(
                "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nClass-Path: x.jar\r\n\r\n"));
    honest(
        "TB-BE-006",
        "ordinary manifest",
        f ->
            f.jarFile(
                "META-INF/MANIFEST.MF",
                "Manifest-Version: 1.0\r\nCreated-By: Maven\r\nBuild-Jdk-Spec: 21\r\n\r\n"));

    hit("TB-BE-007", "JAR in the JAR", f -> f.jarFile("lib/other.jar", "x"));
    hit(
        "TB-BE-007",
        "archive under another name",
        f -> f.jarFile("data/board.txt", ScanFixture.zip(Map.of("a", new byte[] {1}))));
    honest("TB-BE-007", "data file", f -> f.jarFile("data/cards.csv", "PK,1\nPK,2\n"));

    hit("TB-BE-008", "no package", f -> f.java("Loose", "class Loose {}"));
    hit(
        "TB-BE-008",
        "wrong place",
        f ->
            f.jarFile(
                "com/example/Other.class",
                compile("com.example.Real", "package com.example; class Real {}")));
    hit(
        "TB-BE-008",
        "a package of the platform",
        f -> f.java("io.turnbase.gamehost.X", "package io.turnbase.gamehost; public class X {}"));
    honest(
        "TB-BE-008",
        "class for a newer Java, in its place",
        f ->
            f.jarFile(
                "META-INF/versions/21/com/example/Game.class",
                compile("com.example.Game", "package com.example; public final class Game {}")));

    hit(
        "TB-BE-009",
        "damaged class",
        f ->
            f.jarFile(
                "com/example/Broken.class",
                new byte[] {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0, 0, 65, 9}));
    honest(
        "TB-BE-009",
        "package description",
        f -> f.java("com.example.package-info", "@Deprecated package com.example;"));

    hit("TB-BE-010", "no seed", f -> f.part("Object r = new java.util.Random();"));
    hit("TB-BE-010", "math", f -> f.part("double r() { return Math.random(); }"));
    hit(
        "TB-BE-010",
        "shuffle without a seed",
        f -> f.part("void r(java.util.List<String> l) { java.util.Collections.shuffle(l); }"));
    honest(
        "TB-BE-010",
        "with the seed",
        f ->
            f.part(
                "void r(java.util.List<String> l, long seed) {"
                    + " java.util.Collections.shuffle(l, new java.util.Random(seed)); }"));

    hit("TB-BE-011", "milliseconds", f -> f.part("long t = System.currentTimeMillis();"));
    hit("TB-BE-011", "today", f -> f.part("Object t = java.time.LocalDate.now();"));
    hit(
        "TB-BE-011",
        "through a method reference",
        f -> f.part("java.util.function.Supplier<Object> t = java.time.Instant::now;"));
    honest(
        "TB-BE-011",
        "fixed dates and durations",
        f ->
            f.part(
                "Object t = java.time.LocalDate.of(2020, 1, 1)"
                    + ".plusDays(java.time.Duration.ofDays(1).toDays());"));
  }

  private static void frontend() {
    hit("TB-FE-001", "import call", f -> f.script("import('https://cdn.example.com/a.js');"));
    hit(
        "TB-FE-001",
        "import statement",
        f -> f.script("import { a } from \"//cdn.example.com/a.js\"; a();"));
    hit(
        "TB-FE-001",
        "worker",
        f -> f.script("const w = new Worker('https://cdn.example.com/a.js');"));
    hit(
        "TB-FE-001",
        "script tag in a string",
        f ->
            f.script(
                "document.body.innerHTML = '<iframe src=\"https://ads.example.com/\"></iframe>';"));
    hit(
        "TB-FE-001",
        "script element",
        f ->
            f.script(
                "React.createElement('script', { async: true, src: 'https://x.example.com/a.js'"
                    + " });"));
    hit(
        "TB-FE-001",
        "script tag in a page",
        f ->
            f.file(
                "frontend/index.html",
                "<!doctype html>\n<script src='https://cdn.example.com/a.js'></script>"));
    honest(
        "TB-FE-001",
        "scripts from the bundle",
        f ->
            f.script("import { a } from './a.js'; import('./b.js'); new Worker('./w.js'); a();")
                .file(
                    "frontend/index.html",
                    "<!doctype html>\n<script type=\"module\" src=\"main.js\"></script>"));

    hit("TB-FE-002", "call", f -> f.script("fetch('https://api.example.com/score');"));
    hit(
        "TB-FE-002",
        "picture in a style",
        f -> f.file("frontend/a.css", "body { background: url(https://x.example.com/a.png); }"));
    honest(
        "TB-FE-002",
        "names that look like addresses",
        f ->
            f.script(
                """
                // see https://docs.example.com/
                document.createElementNS('http://www.w3.org/2000/svg', 'svg');
                throw new Error('https://react.dev/errors/1');
                const pattern = 'a//b.c';
                """));

    hit("TB-FE-003", "eval", f -> f.script("eval('1+1');"));
    hit("TB-FE-003", "eval by another name", f -> f.script("const run = eval; run('1');"));
    hit("TB-FE-003", "eval on window", f -> f.script("window.eval('1');"));
    hit("TB-FE-003", "eval as text", f -> f.script("window['eval']('1');"));
    hit("TB-FE-003", "new Function", f -> f.script("new Function('return 1')();"));
    hit("TB-FE-003", "constructor", f -> f.script("(() => {}).constructor('return 1')();"));
    hit("TB-FE-003", "timer with text", f -> f.script("setTimeout('step()', 10);"));
    hit(
        "TB-FE-003",
        "code in a page's button",
        f -> f.file("frontend/index.html", "<button onclick=\"go()\">Go</button>"));
    honest(
        "TB-FE-003",
        "functions as functions",
        f ->
            f.script(
                """
                setTimeout(() => step(), 10);
                const parser = { eval: 1 };
                parser.eval;
                if (step instanceof Function || step.constructor === Object) { step(); }
                Function.prototype.call.call(step);
                """));

    hit("TB-FE-004", "one long line", f -> f.script(minifiedOnOneLine()));
    hit("TB-FE-004", "short names on many lines", f -> f.script(renamed()));
    hit(
        "TB-FE-004",
        "one renamed library in a readable file",
        f -> f.script(readable(3000) + renamed()));
    hit(
        "TB-FE-004",
        "script in a page",
        f -> f.file("frontend/index.html", "<p>x</p><script>" + minifiedOnOneLine() + "</script>"));
    hit(
        "TB-FE-004",
        "style on one line",
        f -> f.file("frontend/a.css", ".a{color:red;margin:0 auto}".repeat(80)));
    honest("TB-FE-004", "a long readable file", f -> f.script(readable(3000)));
    honest(
        "TB-FE-004",
        "a small file with short names",
        f -> f.script("const f = (a, b) => a + b;\nconst g = (a, b) => a - b;\nf(g(1, 2), 3);\n"));
    honest(
        "TB-FE-004",
        "a long text on one line",
        f -> f.script(readable(200) + "const rules = '" + "Take one card. ".repeat(900) + "';\n"));

    hit("TB-FE-005", "direct connection", f -> f.script("new RTCPeerConnection();"));
    hit("TB-FE-005", "cookie", f -> f.script("document.cookie = 'a=b';"));
    hit(
        "TB-FE-005",
        "service worker",
        f -> f.script("navigator.serviceWorker.register('./s.js');"));
    honest("TB-FE-005", "a game about cookies", f -> f.script("const jar = {}; jar.cookie = 3;"));

    hit("TB-FE-006", "in the code", f -> f.script("WebAssembly.instantiate(bytes);"));
    hit(
        "TB-FE-006",
        "as a file",
        f -> f.file("frontend/a.wasm", new byte[] {0, 'a', 's', 'm', 1, 0, 0, 0}));
    honest("TB-FE-006", "a word in a text", f -> f.script("log('No WebAssembly here');"));

    hit(
        "TB-FE-007",
        "scrambled names",
        f ->
            f.script(
                IntStream.range(0, 12)
                    .mapToObj(i -> "const _0x4f2a" + i + " = " + i + ";\n")
                    .collect(Collectors.joining())));
    hit(
        "TB-FE-007",
        "escaped text",
        f -> f.script("const t = '" + "\\x68\\u0065".repeat(60) + "';"));
    hit(
        "TB-FE-007",
        "scrambled order",
        f -> f.script("while (true) { switch (order[i++]) { case '0': a(); continue; } break; }"));
    hit("TB-FE-007", "encoded text", f -> f.script("const t = '" + encoded(3000) + "';"));
    honest(
        "TB-FE-007",
        "a table of letters outside ASCII",
        f -> f.script("const letters = '" + "\\u00C0-\\u00D6".repeat(40) + "';\n"));
    honest(
        "TB-FE-007",
        "pictures, tables and state machines",
        f ->
            f.script(
                "const picture = 'data:image/png;base64,"
                    + encoded(3000)
                    + "';\nconst arrow = '\\u2192';\nconst path = '"
                    + "M10 20L30 40".repeat(300)
                    + "';\nwhile (true) { switch (state) { case 1: break; } }\n"));

    hit("TB-FE-008", "miner", f -> f.script("start('stratum+tcp://pool');"));
    honest("TB-FE-008", "a game about mines", f -> f.script("const miner = 'coin hive';"));

    hit("TB-FE-009", "not JavaScript", f -> f.script("const a = 'never closed;\n"));
    hit(
        "TB-FE-009",
        "not UTF-8",
        f -> f.file("frontend/main.js", "const a = '\u00e9';".getBytes(ISO_8859_1)));
    honest(
        "TB-FE-009",
        "patterns, templates and divisions",
        f -> f.script("const a = `x${b / 2 / /[/']/.exec('a').length}y`;\n"));
  }

  private static void filesAndManifest() {
    hit(
        "TB-FI-001",
        "archive named as a picture",
        f -> f.file("frontend/a.png", ScanFixture.zip(Map.of("a", new byte[] {1}))));
    hit("TB-FI-001", "type not listed", f -> f.file("frontend/notes.docx", "x"));
    hit("TB-FI-001", "binary text", f -> f.file("frontend/a.txt", new byte[] {1, 0, 2}));
    honest(
        "TB-FI-001",
        "pictures, sounds, fonts and texts",
        f ->
            f.file("frontend/a.png", bytes(0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0))
                .file("frontend/a.JPG", bytes(0xFF, 0xD8, 0xFF, 0xE0))
                .file("frontend/a.webp", "RIFF\1\2\3\4WEBPVP8 ")
                .file("frontend/a.mp3", bytes(0xFF, 0xFB, 0x90, 0))
                .file("frontend/b.mp3", "ID3\3")
                .file("frontend/a.ogg", "OggS\0")
                .file("frontend/a.woff2", "wOF2\0")
                .file("frontend/a.m4a", "\0\0\0\u0020ftypM4A ")
                .file("frontend/a.svg", "<svg xmlns='http://www.w3.org/2000/svg'/>")
                .file("README.md", "# Rules")
                .file("LICENSE", "Apache")
                .file("frontend/empty.css", ""));

    hit("TB-FI-002", "settings file", f -> f.file("frontend/.env", "KEY=1"));
    hit("TB-FI-002", "folder of a tool", f -> f.file(".git/config", "x"));
    hit("TB-FI-002", "folder of macOS", f -> f.file("__MACOSX/a.txt", "x"));
    honest("TB-FI-002", "dots in a name", f -> f.file("frontend/a.min.v2.css", "p { top: 0; }"));

    hit("TB-FI-003", "shell script", f -> f.file("tools/run.sh", "echo"));
    hit("TB-FI-003", "program as a text", f -> f.file("frontend/a.txt", "\u007fELF"));
    hit("TB-FI-003", "library in the JAR", f -> f.jarFile("linux/fast.so", "x"));
    honest("TB-FI-003", "a text about programs", f -> f.file("info.txt", "MZ is a name. #!"));

    manifestKey("TB-MF-001", "ageRating");
    manifestKey("TB-MF-002", "contentWarnings");
    manifestKey("TB-MF-003", "license");
    manifestKey("TB-MF-004", "assetCredits");

    hit("TB-LB-001", "old jQuery", f -> f.script("/*! jQuery JavaScript Library v3.4.1 */\n"));
    hit(
        "TB-LB-001",
        "old library in the JAR",
        f ->
            f.jarFile(
                "META-INF/maven/org.apache.commons/commons-text/pom.properties",
                "groupId=org.apache.commons\nartifactId=commons-text\nversion=1.9\n"));
    honest(
        "TB-LB-001",
        "fixed versions",
        f ->
            f.script("/*! jQuery JavaScript Library v3.10.0 */\n")
                .jarFile(
                    "META-INF/maven/org.apache.commons/commons-text/pom.properties",
                    "groupId=org.apache.commons\nartifactId=commons-text\nversion=1.10.0\n"));
  }

  private static void manifestKey(String rule, String key) {
    hit(rule, "missing", f -> f.manifest.remove(key));
    honest(rule, "present", f -> {});
  }

  static List<Case> hits() {
    return HITS;
  }

  static List<Case> honest() {
    return HONEST;
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("hits")
  void findsIt(Case it) {
    ScanFixture fixture = new ScanFixture();
    it.change().accept(fixture);
    ScanRules.Rule rule = ScanRules.load().rule(it.rule());

    assertThat(fixture.scan().findings())
        .filteredOn(f -> f.rule().equals(it.rule()))
        .isNotEmpty()
        .allSatisfy(
            f -> {
              assertThat(f.outcome()).isEqualTo(rule.result());
              assertThat(f.file()).isNotBlank();
              assertThat(f.reason()).isNotBlank();
              assertThat(f.fix()).isEqualTo(rule.fix());
            });
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("honest")
  void leavesItAlone(Case it) {
    ScanFixture fixture = new ScanFixture();
    it.change().accept(fixture);

    assertThat(fixture.scan().findings()).isEmpty();
  }

  @Test
  void theSourceOfACreditedAssetIsNotAnAddressTheGameUses() {
    ScanFixture game = new ScanFixture();
    game.manifest
        .withArray("assetCredits")
        .addObject()
        .put("name", "Font")
        .put("author", "A. Author")
        .put("license", "OFL-1.1")
        .put("source", "https://example.com/font");

    assertThat(game.scan().findings()).isEmpty();
  }

  @Test
  void aClassInAReservedPackageIsReportedOnce() {
    ScanReport report =
        new ScanFixture()
            .java(
                "io.turnbase.gamehost.X",
                "package io.turnbase.gamehost; public class X { X next = new X(); }")
            .scan();

    assertThat(report.findings()).extracting(ScanFinding::rule).containsExactly("TB-BE-008");
  }

  @Test
  void everyRuleHasBothKindsOfTest() {
    List<String> rules = ScanRules.load().rules().stream().map(ScanRules.Rule::id).toList();

    assertThat(HITS.stream().map(Case::rule).distinct()).containsExactlyInAnyOrderElementsOf(rules);
    assertThat(HONEST.stream().map(Case::rule).distinct())
        .containsExactlyInAnyOrderElementsOf(rules);
  }

  @Test
  void saysWhereAndWhat() {
    ScanReport report =
        new ScanFixture()
            .part("void load() throws Exception { new java.net.Socket(\"x\", 1); }")
            .script("start();\n\neval('1');\n")
            .scan();

    assertThat(report.passed()).isFalse();
    assertThat(report.rulesVersion()).isEqualTo(1);
    assertThat(report.findings())
        .extracting(ScanFinding::outcome, ScanFinding::file, ScanFinding::reason)
        .containsExactly(
            org.assertj.core.groups.Tuple.tuple(
                Outcome.FAIL,
                "backend/game.jar",
                "com.example.Part.load() uses java.net.Socket. Games have no network."),
            org.assertj.core.groups.Tuple.tuple(
                Outcome.REVIEW, "frontend/main.js:3", "eval runs text as code."));
  }

  @Test
  void aGameWithOnlyThingsToReviewPasses() {
    ScanReport report = new ScanFixture().script("eval('1');").scan();

    assertThat(report.passed()).isTrue();
    assertThat(report.count(Outcome.REVIEW)).isEqualTo(1);
  }

  @Test
  void repeatsOfOneRuleAreCutShort() {
    ScanReport report =
        new ScanFixture().script("fetch('https://a.example.com/');\n".repeat(500)).scan();

    assertThat(report.findings()).hasSize(21);
    assertThat(report.findings().getLast().reason()).isEqualTo("The same in 480 more places.");
  }

  @Test
  void aClassMadeToExhaustMemoryIsOnlyUnreadable() {
    ScanReport report =
        new ScanFixture().jarFile("com/example/Big.class", hugeSwitch("com/example/Big")).scan();

    assertThat(report.findings()).extracting(ScanFinding::rule).contains("TB-BE-009");
  }

  /** A class with a method whose switch claims two billion cases in a few bytes. */
  private static byte[] hugeSwitch(String name) {
    ClassWriter writer = new ClassWriter(0);
    writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, name, null, "java/lang/Object", null);
    MethodVisitor method = writer.visitMethod(Opcodes.ACC_STATIC, "a", "()V", null, null);
    method.visitCode();
    Label end = new Label();
    method.visitInsn(Opcodes.ICONST_0);
    method.visitTableSwitchInsn(0x01020304, 0x01020305, end, end, end);
    method.visitLabel(end);
    method.visitInsn(Opcodes.RETURN);
    method.visitMaxs(1, 0);
    method.visitEnd();
    writer.visitEnd();
    byte[] bytes = writer.toByteArray();
    for (int i = 0; i + 3 < bytes.length; i++) {
      if (bytes[i] == 1 && bytes[i + 1] == 2 && bytes[i + 2] == 3 && bytes[i + 3] == 5) {
        bytes[i] = 0x7F;
      }
    }
    return bytes;
  }

  private static byte[] dynamicCall(String name) {
    ClassWriter writer = new ClassWriter(0);
    writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, name, null, "java/lang/Object", null);
    MethodVisitor method = writer.visitMethod(Opcodes.ACC_STATIC, "a", "()V", null, null);
    method.visitCode();
    method.visitInvokeDynamicInsn(
        "x", "()V", new Handle(Opcodes.H_INVOKESTATIC, name, "boot", "()V", false));
    method.visitInsn(Opcodes.RETURN);
    method.visitMaxs(0, 0);
    method.visitEnd();
    writer.visitEnd();
    return writer.toByteArray();
  }

  private static byte[] compile(String name, String source) {
    return Objects.requireNonNull(
        TestJavaCompiler.compile(true, Map.of(name, source)).get(name.replace('.', '/')));
  }

  private static byte[] bytes(int... values) {
    byte[] bytes = new byte[values.length];
    for (int i = 0; i < values.length; i++) {
      bytes[i] = (byte) values[i];
    }
    return bytes;
  }

  private static String minifiedOnOneLine() {
    return "function a(b,c){return b+c}var d=a(1,2);".repeat(60);
  }

  /** Readable lines, but every name replaced by one of 90 short ones. */
  private static String renamed() {
    return Stream.iterate(0, i -> i + 1)
        .limit(900)
        .map(
            i -> "var " + shortName(i) + " = " + shortName(i * 7) + "(" + shortName(i + 3) + ");\n")
        .collect(Collectors.joining());
  }

  private static String shortName(int i) {
    int n = i % 90;
    return "" + (char) ('a' + n % 26) + (char) ('p' + n / 26);
  }

  private static String readable(int lines) {
    return IntStream.range(0, lines)
        .mapToObj(i -> "const card" + i + " = drawCard(deck, player.hand, " + i + ");\n")
        .collect(Collectors.joining());
  }

  /** Text that looks like encoded bytes, the same on every run. */
  private static String encoded(int length) {
    java.util.Random random = new java.util.Random(7);
    byte[] bytes = new byte[length];
    random.nextBytes(bytes);
    return new String(java.util.Base64.getEncoder().encode(bytes), UTF_8);
  }
}
