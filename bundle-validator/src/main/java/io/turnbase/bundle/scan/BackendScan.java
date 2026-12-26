package io.turnbase.bundle.scan;

import io.turnbase.bundle.ArchiveEntry;
import io.turnbase.bundle.ArchiveReadResult;
import io.turnbase.bundle.ArchiveReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.jar.Attributes;
import java.util.jar.Manifest;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ConstantDynamic;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.MultiANewArrayInsnNode;
import org.objectweb.asm.tree.TryCatchBlockNode;
import org.objectweb.asm.tree.TypeInsnNode;

/**
 * The rules about the backend JAR. Every class is read down to its instructions, and every type and
 * member it names must be one of its own, one of the SDK's, or listed. Reflection and method
 * handles are not listed, so a name made at run time leads nowhere.
 */
final class BackendScan {

  private static final Pattern VERSIONED = Pattern.compile("META-INF/versions/\\d{1,9}/");
  private static final String CLASS = ".class";
  private static final Set<String> ARCHIVES = Set.of("jar", "zip", "war", "ear", "gz", "7z", "rar");

  /** The JAR passed the real limits when the bundle was validated. */
  private static final ArchiveReader.Limits READ_BEFORE =
      new ArchiveReader.Limits(
          Long.MAX_VALUE, Long.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);

  private final FileScan fileScan;
  private final KnownLibraries libraries;
  private final ArchiveReader archiveReader = new ArchiveReader();
  private final Set<String> allowedPackages;
  private final List<String> allowedTrees;
  private final Set<String> allowedClasses;
  private final Set<String> excludedClasses;
  private final Set<String> forbiddenClasses;
  private final Set<String> reflectionPackages;
  private final Map<String, Set<String>> allowedMembers = new HashMap<>();
  private final Set<String> forbiddenMembers;
  private final Map<String, String> reasons = new HashMap<>();
  private final List<String> reservedTrees;
  private final Set<String> bootstraps;
  private final Pattern random;
  private final Pattern clock;
  private final List<String> manifestAttributes;

  BackendScan(ScanRules rules, FileScan fileScan) {
    this.fileScan = fileScan;
    libraries = new KnownLibraries(rules);
    allowedPackages = rules.set("/backend/allowedPackages");
    allowedTrees = rules.list("/backend/allowedPackageTrees");
    allowedClasses = rules.set("/backend/allowedClasses");
    excludedClasses = rules.set("/backend/excludedClasses");
    forbiddenClasses = rules.set("/backend/forbiddenClasses");
    reflectionPackages = rules.set("/backend/reflectionPackages");
    rules
        .at("/backend/allowedMembers")
        .fieldNames()
        .forEachRemaining(
            owner -> allowedMembers.put(owner, rules.set("/backend/allowedMembers/" + owner)));
    forbiddenMembers = rules.set("/backend/forbiddenMembers");
    rules
        .at("/backend/reasons")
        .properties()
        .forEach(reason -> reasons.put(reason.getKey(), reason.getValue().asText()));
    reservedTrees = rules.list("/backend/reservedPackages");
    bootstraps = rules.set("/backend/bootstraps");
    random = globs(rules.list("/backend/random"));
    clock = globs(rules.list("/backend/clock"));
    manifestAttributes = rules.list("/backend/manifestAttributes");
  }

  void scan(ArchiveEntry jar, Findings findings) {
    ArchiveReadResult archive = archiveReader.read(jar.data(), READ_BEFORE);
    if (!archive.ok()) {
      findings.add("TB-BE-009", jar.name(), "The JAR cannot be read.");
      return;
    }
    Map<String, ClassNode> classes = new HashMap<>();
    for (ArchiveEntry entry : archive.entries()) {
      if (entry.directory()) {
        continue;
      }
      if (entry.name().endsWith(CLASS)) {
        ClassNode node = readClass(jar.name(), entry, findings);
        if (node != null) {
          classes.put(entry.name(), node);
        }
      } else {
        scanFile(jar.name(), entry, findings);
      }
    }
    Map<String, ClassNode> own = new HashMap<>();
    for (ClassNode node : classes.values()) {
      own.put(node.name, node);
    }
    classes.entrySet().stream()
        .sorted(Map.Entry.comparingByKey())
        .forEach(
            entry -> {
              try {
                new ClassScan(jar.name(), entry.getValue(), own, findings).scan();
              } catch (RuntimeException | StackOverflowError e) {
                // Class files carry types as text, and nothing has checked that text yet.
                findings.add("TB-BE-009", jar.name(), entry.getKey() + " cannot be read.");
              }
            });
  }

  private static @Nullable ClassNode readClass(String jar, ArchiveEntry entry, Findings findings) {
    ClassNode node = new ClassNode();
    try {
      new ClassReader(entry.data()).accept(node, ClassReader.SKIP_FRAMES | ClassReader.SKIP_DEBUG);
    } catch (RuntimeException | OutOfMemoryError | StackOverflowError e) {
      // A few bytes can claim a table of two billion entries. The error comes from that one
      // request, which was refused, so there is nothing to recover from.
      findings.add("TB-BE-009", jar, entry.name() + " cannot be read.");
      return null;
    }
    checkPlace(jar, entry.name(), node.name, findings);
    return node;
  }

  private static void checkPlace(String jar, String path, String name, Findings findings) {
    String place = VERSIONED.matcher(path).replaceFirst("");
    if (place.equals("module-info.class")) {
      return;
    }
    if (!place.equals(name + CLASS)) {
      findings.add("TB-BE-008", jar, path + " holds the class " + dotted(name) + ".");
    } else if (name.indexOf('/') < 0) {
      findings.add("TB-BE-008", jar, "The class " + name + " has no package.");
    }
  }

  private void scanFile(String jar, ArchiveEntry entry, Findings findings) {
    String name = entry.name();
    if (ARCHIVES.contains(FileScan.typeOf(name)) || FileScan.isArchive(entry.data())) {
      findings.add("TB-BE-007", jar, name + " is an archive.");
    } else if (fileScan.isProgram(entry)) {
      findings.add("TB-FI-003", jar, name + " is a program or part of one.");
    } else if (name.toUpperCase(Locale.ROOT).equals("META-INF/MANIFEST.MF")) {
      scanManifest(jar, entry.data(), findings);
    } else if (name.startsWith("META-INF/maven/") && name.endsWith("/pom.properties")) {
      scanMaven(jar, entry.data(), findings);
    }
  }

  private void scanManifest(String jar, byte[] data, Findings findings) {
    Manifest manifest;
    try {
      manifest = new Manifest(new ByteArrayInputStream(data));
    } catch (IOException | RuntimeException e) {
      findings.add("TB-BE-006", jar, "META-INF/MANIFEST.MF cannot be read.");
      return;
    }
    for (String name : manifestAttributes) {
      Attributes.Name attribute = new Attributes.Name(name);
      if (manifest.getMainAttributes().containsKey(attribute)
          || manifest.getEntries().values().stream().anyMatch(a -> a.containsKey(attribute))) {
        findings.add("TB-BE-006", jar, "META-INF/MANIFEST.MF contains " + name + ".");
      }
    }
  }

  private void scanMaven(String jar, byte[] data, Findings findings) {
    Properties properties = new Properties();
    try {
      properties.load(new StringReader(String.valueOf(FileScan.asText(data))));
    } catch (IOException | IllegalArgumentException e) {
      return;
    }
    libraries.scanMaven(
        jar,
        properties.getProperty("groupId") + ":" + properties.getProperty("artifactId"),
        properties.getProperty("version", ""),
        findings);
  }

  /** One class and everything it names. */
  private final class ClassScan {
    private final String jar;
    private final ClassNode node;
    private final Map<String, ClassNode> own;
    private final Findings findings;
    private String where;

    ClassScan(String jar, ClassNode node, Map<String, ClassNode> own, Findings findings) {
      this.jar = jar;
      this.node = node;
      this.own = own;
      this.findings = findings;
      this.where = dotted(node.name);
    }

    void scan() {
      if (isUnder(reservedTrees, where)) {
        findings.add("TB-BE-008", jar, where + " is in a package that belongs to somebody else.");
      }
      useClass(node.superName);
      node.interfaces.forEach(this::useClass);
      for (FieldNode field : node.fields) {
        where = dotted(node.name) + "." + field.name;
        useType(Type.getType(field.desc));
      }
      for (MethodNode method : node.methods) {
        where = dotted(node.name) + "." + method.name + "()";
        scan(method);
      }
    }

    private void scan(MethodNode method) {
      if ((method.access & Opcodes.ACC_NATIVE) != 0) {
        findings.add("TB-BE-005", jar, where + " is a native method.");
      }
      useType(Type.getMethodType(method.desc));
      method.exceptions.forEach(this::useClass);
      for (TryCatchBlockNode block : method.tryCatchBlocks) {
        useClass(block.type);
      }
      for (AbstractInsnNode instruction : method.instructions) {
        switch (instruction) {
          case MethodInsnNode call -> useMember(call.owner, call.name, call.desc);
          case FieldInsnNode access -> useMember(access.owner, access.name, access.desc);
          case TypeInsnNode type -> useClass(type.desc);
          case MultiANewArrayInsnNode array -> useType(Type.getType(array.desc));
          case InvokeDynamicInsnNode call -> useDynamic(call.bsm, call.bsmArgs, call.desc);
          case LdcInsnNode constant -> useConstant(constant.cst);
          default -> {}
        }
      }
    }

    /** A constant in ordinary code, where javac never puts a handle or a method type. */
    private void useConstant(Object constant) {
      if (constant instanceof Handle
          || constant instanceof Type type && type.getSort() == Type.METHOD) {
        findings.add("TB-BE-003", jar, where + " uses a method handle.");
      }
      useArgument(constant);
    }

    private void useArgument(Object argument) {
      switch (argument) {
        case Type type -> useType(type);
        case Handle handle -> useMember(handle.getOwner(), handle.getName(), handle.getDesc());
        case ConstantDynamic dynamic -> {
          Object[] arguments = new Object[dynamic.getBootstrapMethodArgumentCount()];
          for (int i = 0; i < arguments.length; i++) {
            arguments[i] = dynamic.getBootstrapMethodArgument(i);
          }
          useDynamic(dynamic.getBootstrapMethod(), arguments, dynamic.getDescriptor());
        }
        default -> {}
      }
    }

    private void useDynamic(Handle bootstrap, Object[] arguments, String descriptor) {
      String name = dotted(bootstrap.getOwner()) + "." + bootstrap.getName();
      if (!bootstraps.contains(name)) {
        findings.add("TB-BE-004", jar, where + " makes a dynamic call through " + name + "().");
      }
      useType(Type.getType(descriptor));
      for (Object argument : arguments) {
        useArgument(argument);
      }
    }

    private void useMember(String owner, String name, String descriptor) {
      useClass(owner);
      useType(Type.getType(descriptor));
      if (owner.startsWith("[")) {
        return;
      }
      String declaring = dotted(declaringClass(owner, name, descriptor));
      String member = declaring + "." + name;
      Set<String> allowed = allowedMembers.get(declaring);
      if (allowed != null && !allowed.contains(name) || forbiddenMembers.contains(member)) {
        String rule = declaring.equals("java.lang.Class") ? "TB-BE-003" : "TB-BE-002";
        findings.add(rule, jar, where + " uses " + member + "." + reason(member));
      }
      String call = member + descriptor;
      if (random.matcher(call).matches()) {
        findings.add("TB-BE-010", jar, where + " uses " + member + "().");
      } else if (clock.matcher(call).matches()) {
        findings.add("TB-BE-011", jar, where + " uses " + member + "().");
      }
    }

    /** The class outside the JAR a call through one of the game's own classes ends in, if any. */
    private String declaringClass(String owner, String name, String descriptor) {
      Set<String> seen = new HashSet<>();
      String current = owner;
      while (seen.add(current)) {
        ClassNode declaring = own.get(current);
        if (declaring == null
            || declaring.superName == null
            || declaring.methods.stream()
                .anyMatch(m -> m.name.equals(name) && m.desc.equals(descriptor))) {
          return current;
        }
        current = declaring.superName;
      }
      return owner;
    }

    private void useType(Type type) {
      switch (type.getSort()) {
        case Type.METHOD -> {
          useType(type.getReturnType());
          for (Type argument : type.getArgumentTypes()) {
            useType(argument);
          }
        }
        case Type.ARRAY -> useType(type.getElementType());
        case Type.OBJECT -> useClass(type.getInternalName());
        default -> {}
      }
    }

    private void useClass(@Nullable String internalName) {
      if (internalName == null) {
        return;
      }
      if (internalName.startsWith("[")) {
        useType(Type.getType(internalName));
        return;
      }
      if (own.containsKey(internalName)) {
        return;
      }
      String name = dotted(internalName);
      String pack = name.substring(0, Math.max(0, name.lastIndexOf('.')));
      int nested = name.indexOf('$', pack.length() + 2);
      String outer = nested < 0 ? name : name.substring(0, nested);
      if (reflectionPackages.contains(pack)) {
        findings.add("TB-BE-003", jar, where + " uses " + name + ".");
      } else if (forbiddenClasses.contains(outer)) {
        findings.add("TB-BE-002", jar, where + " uses " + name + "." + reason(name));
      } else if (excludedClasses.contains(outer)
          || !allowedPackages.contains(pack)
              && !allowedClasses.contains(outer)
              && !isUnder(allowedTrees, name)) {
        findings.add("TB-BE-001", jar, where + " uses " + name + "." + reason(name));
      }
    }
  }

  /** The reason written for the longest package or name this one is under, after a space. */
  private String reason(String name) {
    for (String part = name; !part.isEmpty(); part = parent(part)) {
      String reason = reasons.get(part);
      if (reason != null) {
        return " " + reason;
      }
    }
    return "";
  }

  private static String parent(String name) {
    return name.substring(0, Math.max(0, name.lastIndexOf('.')));
  }

  private static boolean isUnder(List<String> trees, String name) {
    return trees.stream().anyMatch(tree -> name.startsWith(tree + "."));
  }

  private static String dotted(String internalName) {
    return internalName.replace('/', '.');
  }

  /** One pattern for a list of names in which a star stands for anything. */
  private static Pattern globs(List<String> globs) {
    StringBuilder pattern = new StringBuilder();
    for (String glob : globs) {
      pattern.append(pattern.isEmpty() ? "" : "|");
      for (String part : glob.split("((?<=\\*)|(?=\\*))")) {
        pattern.append(part.equals("*") ? ".*" : Pattern.quote(part));
      }
    }
    return Pattern.compile(pattern.toString(), Pattern.DOTALL);
  }
}
