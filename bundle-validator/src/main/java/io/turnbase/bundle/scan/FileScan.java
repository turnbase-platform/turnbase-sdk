package io.turnbase.bundle.scan;

import io.turnbase.bundle.ArchiveEntry;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** The rules about files: what kinds a bundle may hold, and that each is what its name says. */
final class FileScan {

  private final Set<String> images;
  private final Set<String> sounds;
  private final Set<String> fonts;
  private final Set<String> texts;
  private final Set<String> others;
  private final Set<String> namesWithoutType;
  private final Set<String> hiddenNames;
  private final Set<String> programs;

  FileScan(ScanRules rules) {
    images = rules.set("/files/images");
    sounds = rules.set("/files/sounds");
    fonts = rules.set("/files/fonts");
    texts = rules.set("/files/text");
    others = rules.set("/files/other");
    namesWithoutType = rules.set("/files/namesWithoutType");
    hiddenNames = rules.set("/files/hiddenNames");
    programs = rules.set("/files/programs");
  }

  /** Returns whether the file is of a kind whose content is worth reading. */
  boolean scan(ArchiveEntry entry, Findings findings) {
    String name = entry.name();
    String hidden = hiddenPart(name);
    if (hidden != null) {
      findings.add("TB-FI-002", name, "\"" + hidden + "\" is a hidden file or folder.");
      return false;
    }
    if (isProgram(entry)) {
      findings.add("TB-FI-003", name, "This is a program or part of one.");
      return false;
    }
    String type = typeOf(name);
    if (!isListed(type) && !namesWithoutType.contains(lastPart(name))) {
      findings.add(
          "TB-FI-001",
          name,
          type.isEmpty() ? "The file has no type." : "\"." + type + "\" is not a listed type.");
      return false;
    }
    if (!matches(type, entry.data())) {
      findings.add("TB-FI-001", name, "The content is not what the name says.");
      return false;
    }
    return true;
  }

  boolean isProgram(ArchiveEntry entry) {
    byte[] data = entry.data();
    String type = typeOf(entry.name());
    return programs.contains(type)
        || starts(data, 0, "\u007fELF")
        || starts(data, 0, 0xCA, 0xFE, 0xBA, 0xBE)
        || starts(data, 0, 0xCF, 0xFA, 0xED, 0xFE)
        || starts(data, 0, 0xCE, 0xFA, 0xED, 0xFE)
        || isWindowsProgram(data)
        || starts(data, 0, "#!") && !type.equals("js") && !type.equals("mjs");
  }

  static boolean isArchive(byte[] data) {
    return starts(data, 0, 'P', 'K', 3, 4)
        || starts(data, 0, 'P', 'K', 5, 6)
        || starts(data, 0, 0x1F, 0x8B)
        || starts(data, 0, "Rar!")
        || starts(data, 0, '7', 'z', 0xBC, 0xAF);
  }

  static String typeOf(String name) {
    String last = lastPart(name);
    int dot = last.lastIndexOf('.');
    return dot < 0 ? "" : last.substring(dot + 1).toLowerCase(Locale.ROOT);
  }

  /** The file as text, or {@code null} when it is not UTF-8. */
  static @Nullable String asText(byte[] data) {
    try {
      String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
      return text.startsWith("\uFEFF") ? text.substring(1) : text;
    } catch (CharacterCodingException e) {
      return null;
    }
  }

  private @Nullable String hiddenPart(String name) {
    for (String part : name.split("/", -1)) {
      if (part.startsWith(".") || hiddenNames.contains(part)) {
        return part;
      }
    }
    return null;
  }

  private boolean isListed(String type) {
    return images.contains(type)
        || sounds.contains(type)
        || fonts.contains(type)
        || texts.contains(type)
        || others.contains(type);
  }

  private boolean matches(String type, byte[] data) {
    return switch (type) {
      case "png" -> starts(data, 0, 0x89, 'P', 'N', 'G');
      case "jpg", "jpeg" -> starts(data, 0, 0xFF, 0xD8, 0xFF);
      case "gif" -> starts(data, 0, "GIF8");
      case "ico" -> starts(data, 0, 0, 0, 1, 0);
      case "webp" -> starts(data, 0, "RIFF") && starts(data, 8, "WEBP");
      case "wav" -> starts(data, 0, "RIFF") && starts(data, 8, "WAVE");
      case "avif", "mp4", "m4a" -> starts(data, 4, "ftyp");
      case "mp3" -> starts(data, 0, "ID3") || isMpegFrame(data);
      case "ogg" -> starts(data, 0, "OggS");
      case "webm" -> starts(data, 0, 0x1A, 0x45, 0xDF, 0xA3);
      case "woff" -> starts(data, 0, "wOFF");
      case "woff2" -> starts(data, 0, "wOF2");
      case "ttf", "otf" ->
          starts(data, 0, 0, 1, 0, 0) || starts(data, 0, "OTTO") || starts(data, 0, "true");
      case "wasm" -> starts(data, 0, 0, 'a', 's', 'm');
      // The scan of scripts says itself when it cannot read one.
      case "js", "mjs" -> !isArchive(data);
      default -> isPlainText(data);
    };
  }

  private static boolean isPlainText(byte[] data) {
    for (byte b : data) {
      if (b == 0) {
        return false;
      }
    }
    return !isArchive(data) && asText(data) != null;
  }

  private static boolean isMpegFrame(byte[] data) {
    return data.length > 1 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xE0) == 0xE0;
  }

  /** "MZ" alone could begin a text, so the address of the second header is checked as well. */
  private static boolean isWindowsProgram(byte[] data) {
    if (!starts(data, 0, "MZ") || data.length < 64) {
      return false;
    }
    int at =
        (data[60] & 0xFF)
            | (data[61] & 0xFF) << 8
            | (data[62] & 0xFF) << 16
            | (data[63] & 0xFF) << 24;
    return at >= 0 && at < data.length - 1 && data[at] == 'P' && data[at + 1] == 'E';
  }

  private static String lastPart(String name) {
    return name.substring(name.lastIndexOf('/') + 1);
  }

  private static boolean starts(byte[] data, int at, String text) {
    return starts(data, at, text.chars().toArray());
  }

  private static boolean starts(byte[] data, int at, int... expected) {
    if (data.length < at + expected.length) {
      return false;
    }
    for (int i = 0; i < expected.length; i++) {
      if ((data[at + i] & 0xFF) != expected[i]) {
        return false;
      }
    }
    return true;
  }
}
