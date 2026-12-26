# Game guidelines

<!-- Written from bundle-validator/src/main/resources/scan/rules.json. Do not edit by hand:
     java -jar turnbase-check.jar --guidelines > docs/game-guidelines.md -->

Rules version 1. These are all the rules an uploaded game is checked against. The platform and the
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

## Results

| Result | Meaning |
|---|---|
| FAIL | The upload is refused until this is fixed. |
| REVIEW | The upload is accepted, and a person looks at this before listing. |
| INFO | Advice only. |

## All rules

| Rule | Result | In one line |
|---|---|---|
| [TB-BE-001](#tb-be-001) | FAIL | Only the listed Java classes |
| [TB-BE-002](#tb-be-002) | FAIL | No threads, processes, class loading or environment |
| [TB-BE-003](#tb-be-003) | FAIL | No reflection or method handles |
| [TB-BE-004](#tb-be-004) | FAIL | Only the Java compiler's own dynamic calls |
| [TB-BE-005](#tb-be-005) | FAIL | No native methods |
| [TB-BE-006](#tb-be-006) | FAIL | No agents or access grants in the JAR manifest |
| [TB-BE-007](#tb-be-007) | FAIL | No archive inside the JAR |
| [TB-BE-008](#tb-be-008) | FAIL | Every class in its own package and place |
| [TB-BE-009](#tb-be-009) | FAIL | Every class can be read |
| [TB-BE-010](#tb-be-010) | REVIEW | Random numbers come from the seed |
| [TB-BE-011](#tb-be-011) | REVIEW | No clock readings |
| [TB-FE-001](#tb-fe-001) | FAIL | No script or frame from another address |
| [TB-FE-002](#tb-fe-002) | REVIEW | No other outside address |
| [TB-FE-003](#tb-fe-003) | REVIEW | No text run as code |
| [TB-FE-004](#tb-fe-004) | FAIL | No minified code |
| [TB-FE-005](#tb-fe-005) | REVIEW | No service workers, direct connections or cookies |
| [TB-FE-006](#tb-fe-006) | REVIEW | WebAssembly is looked at |
| [TB-FE-007](#tb-fe-007) | REVIEW | No hidden logic |
| [TB-FE-008](#tb-fe-008) | REVIEW | No names of known coin miners |
| [TB-FE-009](#tb-fe-009) | REVIEW | Every script can be read |
| [TB-FI-001](#tb-fi-001) | FAIL | Only listed file types, with matching content |
| [TB-FI-002](#tb-fi-002) | FAIL | No hidden files |
| [TB-FI-003](#tb-fi-003) | FAIL | No programs |
| [TB-MF-001](#tb-mf-001) | FAIL | The manifest declares an age rating |
| [TB-MF-002](#tb-mf-002) | FAIL | The manifest declares content warnings |
| [TB-MF-003](#tb-mf-003) | FAIL | The manifest declares a licence |
| [TB-MF-004](#tb-mf-004) | FAIL | The manifest credits assets made by others |
| [TB-LB-001](#tb-lb-001) | REVIEW | No library with a published security hole |

### TB-BE-001

**Only the listed Java classes** (FAIL)

A game backend computes the next state and nothing else. It needs no network, no files and no other libraries at run time, so everything outside the list is refused.

- Example: `new java.net.Socket("example.com", 80)`
- What to do: Remove the use, or replace it with a listed class, the SDK or your own code inside the JAR.

### TB-BE-002

**No threads, processes, class loading or environment** (FAIL)

These parts of java.lang reach the machine under the game. A game runs one call at a time and gets everything it may know through its context.

- Example: `System.getenv("HOME"), new Thread(...), System.exit(0)`
- What to do: Remove the call. Settings belong in the manifest's parameters, and work belongs in the call that needs it.

### TB-BE-003

**No reflection or method handles** (FAIL)

Reflection reaches classes by a name made at run time, so nobody can tell from the code what is used.

- Example: `Class.forName(name).getMethods()`
- What to do: Call the class directly, or choose between implementations with a switch.

### TB-BE-004

**Only the Java compiler's own dynamic calls** (FAIL)

Lambdas, string joining, records and pattern matching compile to dynamic calls through known factories. Any other factory can link code nobody sees.

- Example: `an invokedynamic instruction with a bootstrap method of your own`
- What to do: Compile with javac and without tools that rewrite class files.

### TB-BE-005

**No native methods** (FAIL)

Native code cannot be checked and does not follow Java's rules.

- Example: `native int fastMove(int board);`
- What to do: Write the method in Java.

### TB-BE-006

**No agents or access grants in the JAR manifest** (FAIL)

These manifest entries change how Java itself runs or bring in other files.

- Example: `Premain-Class: com.example.Agent`
- What to do: Remove the named line from META-INF/MANIFEST.MF.

### TB-BE-007

**No archive inside the JAR** (FAIL)

Java does not load a JAR inside a JAR, so it is either useless or hidden.

- Example: `lib/other.jar inside backend/game.jar`
- What to do: Unpack the library's classes into the JAR (a shaded or fat JAR), or remove it.

### TB-BE-008

**Every class in its own package and place** (FAIL)

A class without a package, in the wrong place or with a name that belongs to Java or the platform can stand in for another class.

- Example: `Game.class at the top of the JAR, or a class named java.util.Helper`
- What to do: Put the class in a package of your own, and build the JAR with a normal build tool.

### TB-BE-009

**Every class can be read** (FAIL)

A class file that cannot be read cannot be checked.

- Example: `a damaged .class file`
- What to do: Rebuild the JAR from a clean checkout.

### TB-BE-010

**Random numbers come from the seed** (REVIEW)

With the seed a game can be replayed and a complaint can be checked. Without it nobody can tell whether the dice were fair.

- Example: `Math.random(), new Random(), UUID.randomUUID()`
- What to do: Create one java.util.Random from InitContext.seed() and keep what you need in the state.

### TB-BE-011

**No clock readings** (REVIEW)

A result that depends on the time cannot be replayed.

- Example: `System.currentTimeMillis(), Instant.now()`
- What to do: Leave time out of the rules. A countdown that is only shown belongs in the frontend.

### TB-FE-001

**No script or frame from another address** (FAIL)

Code loaded from another address can change after the check. The browser blocks it as well, so it never works on the platform.

- Example: `import("https://cdn.example.com/lib.js")`
- What to do: Put the script in the bundle. Remove the frame.

### TB-FE-002

**No other outside address** (REVIEW)

The browser blocks calls to other addresses. An address in the code can also lead players away from the platform.

- Example: `fetch("https://api.example.com/score")`
- What to do: Put the file in the bundle and use a relative address. Tell the reviewer what a remaining link is for.

### TB-FE-003

**No text run as code** (REVIEW)

Code made from text at run time cannot be read beforehand.

- Example: `eval(text), new Function(text), setTimeout("step()", 100)`
- What to do: Write the code as code: pass a function to setTimeout, use JSON.parse for data.

### TB-FE-004

**No minified code** (FAIL)

Reviewers must be able to read the code. This includes libraries, and a source map does not replace readable code, because nobody can tell whether it belongs to the file.

- Example: `function a(b,c){return b+c}var d=a(1,2) and so on, on one long line`
- What to do: Build without minifying. For a library, use its readable build.

### TB-FE-005

**No service workers, direct connections or cookies** (REVIEW)

The platform's frame blocks them or gives them nothing to do. A game that tries is worth a look.

- Example: `new RTCPeerConnection(), document.cookie`
- What to do: Remove the use. Everything between players goes through the SDK.

### TB-FE-006

**WebAssembly is looked at** (REVIEW)

WebAssembly is allowed but cannot be read like source code.

- Example: `WebAssembly.instantiate(bytes)`
- What to do: Nothing to fix. Tell the reviewer where the source is and how it was built.

### TB-FE-007

**No hidden logic** (REVIEW)

Encoded text tables, scrambled control flow and long encoded text exist to stop people from reading the code.

- Example: `const _0x4f2a = ["\x68\x65"]; while (true) { switch (order[i++]) { ... } }`
- What to do: Build without an obfuscator. Ship data as a file of its own, such as JSON or an image.

### TB-FE-008

**No names of known coin miners** (REVIEW)

A game must not use the player's computer to earn money.

- Example: `coinhive, cryptonight, stratum+tcp`
- What to do: Remove the library. If the name means something else in your game, tell the reviewer.

### TB-FE-009

**Every script can be read** (REVIEW)

A script that cannot be read as JavaScript cannot be checked by the other rules.

- Example: `a string that is never closed`
- What to do: Check the named line. Split a file that is too large.

### TB-FI-001

**Only listed file types, with matching content** (FAIL)

A file that is not what its name says has no honest reason to be in a bundle.

- Example: `a ZIP file named board.png, or notes.docx`
- What to do: Remove the file, or save it in a listed format with the right ending.

### TB-FI-002

**No hidden files** (FAIL)

Hidden files come from tools and may hold keys or passwords.

- Example: `.env, .git/config, __MACOSX/`
- What to do: Leave the file out of the bundle.

### TB-FI-003

**No programs** (FAIL)

A game consists of one Java backend and files for the browser. Nothing else is ever started.

- Example: `tools/run.sh, helper.exe`
- What to do: Remove the file.

### TB-MF-001

**The manifest declares an age rating** (FAIL)

Players and parents must see it before they start a game.

- Example: `"ageRating": 7`
- What to do: Add "ageRating" with 3, 7, 12, 16 or 18.

### TB-MF-002

**The manifest declares content warnings** (FAIL)

Players must be able to avoid content. An empty list says there is nothing to warn about, and a missing one says nothing.

- Example: `"contentWarnings": ["violence"]`
- What to do: Add "contentWarnings" with the warnings that apply, or [] for none.

### TB-MF-003

**The manifest declares a licence** (FAIL)

The platform may only serve what it is allowed to serve.

- Example: `"license": "Apache-2.0"`
- What to do: Add "license", such as an SPDX name or "All rights reserved".

### TB-MF-004

**The manifest credits assets made by others** (FAIL)

Pictures, sounds, fonts and code by others need their author's permission. An empty list says that everything is your own work.

- Example: `"assetCredits": [{ "name": "Card sounds", "author": "A. Author", "license": "CC0-1.0" }]`
- What to do: Add "assetCredits" with name, author and licence of each, or [] for none.

### TB-LB-001

**No library with a published security hole** (REVIEW)

A known hole is the easiest one to use. The list ships with the rules and covers only libraries that name themselves in the bundle.

- Example: `jQuery 3.4.1`
- What to do: Update the library to the named version or a later one.

## Java classes a backend may use

Your own classes inside the JAR, and everything in these packages except what TB-BE-002 and TB-BE-003 forbid:

`java.lang`, `java.lang.annotation`, `java.math`, `java.nio.charset`, `java.text`, `java.time`, `java.time.chrono`, `java.time.format`, `java.time.temporal`, `java.util`, `java.util.function`, `java.util.regex`, `java.util.stream`, `com.fasterxml.jackson.annotation`.

Also `io.turnbase.gdk` with all packages below it, and these classes: `java.io.IOException`, `java.io.Serializable`, `java.io.UncheckedIOException`, `java.lang.constant.ClassDesc`. Not allowed: `java.util.Formatter`.

If a harmless class is missing, ask for it in an issue. The list changes in public.

## File types

| Kind | Endings |
|---|---|
| images | `avif`, `gif`, `ico`, `jpeg`, `jpg`, `png`, `webp` |
| sounds | `m4a`, `mp3`, `mp4`, `ogg`, `wav`, `webm` |
| fonts | `otf`, `ttf`, `woff`, `woff2` |
| text | `css`, `csv`, `glsl`, `html`, `js`, `json`, `map`, `md`, `mjs`, `svg`, `txt` |
| other | `wasm` |

The content must match the ending. Files without an ending may be named `AUTHORS`, `COPYING`, `LICENSE`, `NOTICE`, `README`.

## How minified code is measured

Comments and names after a dot do not count, and a text in quotes counts as two characters, however long it is. Files with less than 1000 characters of code are not measured. A script is minified when one of these is true:

- More than 50% of its code is on lines longer than 300 characters.
- In any stretch of 10000 characters of code, at least 60% of the names have 2 characters or fewer, with at least 50 different ones.

For a stylesheet only the first one counts.

With esbuild, leave out `--minify`. With Vite, set `build.minify` to `false`.

## What no scan can decide

These are not allowed either. Reviewers and reports from players decide them:

- Pretending to be another person, company or game.
- Pictures, sounds, texts or names used without permission.
- Hateful, sexual or illegal content, and content that does not fit the declared age rating.
- Mining coins, showing advertisements or tracking players.
- Asking players for passwords, payments or personal data.
- Cheating players: hidden odds, rigged results or rules that differ from the description.
