/*
 * SonarQube IaC Plugin
 * Copyright (C) SonarSource Sàrl
 * mailto:info AT sonarsource DOT com
 *
 * You can redistribute and/or modify this program under the terms of
 * the Sonar Source-Available License Version 1, as published by SonarSource Sàrl.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the Sonar Source-Available License for more details.
 *
 * You should have received a copy of the Sonar Source-Available License
 * along with this program; if not, see https://sonarsource.com/license/ssal/
 */
package org.sonar.iac.common.yaml;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.sonar.iac.common.api.tree.impl.TextPointer;
import org.sonar.iac.common.api.tree.impl.TextRange;
import org.sonar.iac.common.yaml.tree.ScalarTree;

/** Maps decoded YAML scalar characters to their original source spans; ambiguous mappings are rejected. */
public final class YamlScalarSource {
  public record DecodedScalar(String value, List<TextRange> ranges, TextRange origin) {

  }

  private final String text;
  private final int[] lineStarts;

  public YamlScalarSource(String text) {
    this.text = text;
    var starts = new ArrayList<Integer>();
    starts.add(0);
    int i = 0;
    while (i < text.length()) {
      if (text.charAt(i) == '\r') {
        if (i + 1 < text.length() && text.charAt(i + 1) == '\n') {
          i++;
        }
        starts.add(i + 1);
      } else if (text.charAt(i) == '\n') {
        starts.add(i + 1);
      }
      i++;
    }
    lineStarts = starts.stream().mapToInt(Integer::intValue).toArray();
  }

  /** Returns null when a decoded character cannot be mapped unambiguously to the original scalar. */
  @Nullable
  public DecodedScalar scalar(ScalarTree scalar) {
    var metadata = scalar.metadata();
    // The line index avoids counting code points from the start of the file for every scalar; columns count code points too.
    var position = metadata.textRange().start();
    int start = text.offsetByCodePoints(lineStarts[position.line() - 1], position.lineOffset());
    int end = text.offsetByCodePoints(start, metadata.endPointer() - metadata.startPointer());
    var decoder = new ScalarDecoder(text.substring(start, end), start, scalar.style());
    decoder.decode();
    return align(scalar.value(), decoder.decoded.toString(), decoder.spans, scalar.textRange());
  }

  private static int contentStart(String raw) {
    int content = 0;
    while (content < raw.length() && (raw.charAt(content) == '&' || raw.charAt(content) == '!')) {
      while (content < raw.length() && !Character.isWhitespace(raw.charAt(content))) {
        content++;
      }
      content = whitespaceEnd(raw, content);
    }
    return content;
  }

  private final class ScalarDecoder {
    private final String raw;
    private final int start;
    private final ScalarTree.Style style;
    private final int limit;
    private final StringBuilder decoded = new StringBuilder();
    private final List<TextRange> spans = new ArrayList<>();
    private int cursor;

    private ScalarDecoder(String raw, int start, ScalarTree.Style style) {
      this.raw = raw;
      this.start = start;
      this.style = style;
      boolean quoted = style == ScalarTree.Style.DOUBLE_QUOTED || style == ScalarTree.Style.SINGLE_QUOTED;
      cursor = quoted ? (contentStart(raw) + 1) : contentStart(raw);
      limit = quoted ? (raw.length() - 1) : raw.length();
      if (style == ScalarTree.Style.LITERAL || style == ScalarTree.Style.FOLDED) {
        cursor = contentAfterHeader(raw);
      }
    }

    // YAML also breaks lines on a lone CR, and a block scalar without content at the end of the file has no line break after its header.
    private static int contentAfterHeader(String raw) {
      for (int i = 0; i < raw.length(); i++) {
        if (raw.charAt(i) == '\n') {
          return i + 1;
        }
        if (raw.charAt(i) == '\r') {
          return (i + 1 < raw.length() && raw.charAt(i + 1) == '\n') ? (i + 2) : (i + 1);
        }
      }
      return raw.length();
    }

    private TextPointer pointer(int offset) {
      int index = Arrays.binarySearch(lineStarts, offset);
      int line = index >= 0 ? index : -(index + 2);
      return new TextPointer(line + 1, offset - lineStarts[line]);
    }

    private void decode() {
      while (cursor < limit) {
        int first = cursor;
        var unit = readUnit();
        var span = new TextRange(pointer(start + first), pointer(start + cursor));
        decoded.append(unit);
        for (int j = 0; j < unit.length(); j++) {
          spans.add(span);
        }
      }
    }

    private String readUnit() {
      char c = raw.charAt(cursor);
      cursor++;
      if (style == ScalarTree.Style.SINGLE_QUOTED && c == '\'' && cursor < limit && raw.charAt(cursor) == '\'') {
        cursor++;
      } else if (style == ScalarTree.Style.DOUBLE_QUOTED && c == '\\' && cursor < limit) {
        return readEscape();
      } else if (c == '\r') {
        skipLineFeed(c);
        return "\n";
      }

      return String.valueOf(c);
    }

    private String readEscape() {
      char escape = raw.charAt(cursor);
      cursor++;
      int digits = switch (escape) {
        case 'x' -> 2;
        case 'u' -> 4;
        case 'U' -> 8;
        default -> 0;
      };
      if (digits > 0) {
        var unit = new String(Character.toChars(Integer.parseUnsignedInt(raw.substring(cursor, cursor + digits), 16)));
        cursor += digits;
        return unit;
      }

      if (escape == '\n' || escape == '\r') {
        skipLineFeed(escape);
        skipIndentation();
        return "";
      }

      return escapedCharacter(escape);
    }

    private void skipLineFeed(char c) {
      if (c == '\r' && cursor < limit && raw.charAt(cursor) == '\n') {
        cursor++;
      }
    }

    private void skipIndentation() {
      while (cursor < limit && (raw.charAt(cursor) == ' ' || raw.charAt(cursor) == '\t')) {
        cursor++;
      }
    }
  }

  /**
   * YAML double-quoted escape names from <a href="https://yaml.org/spec/1.2.2/#57-escaped-characters">YAML 1.2.2 section 5.7</a>.
   * Hexadecimal escapes and escaped line breaks are handled by readEscape; space, quote, slash and backslash map to themselves.
   * The YAML parser rejects unrecognized escapes before this source mapping runs.
   */
  private static String escapedCharacter(char escape) {
    return switch (escape) {
      case '0' -> "\0";
      case 'a' -> "\u0007";
      case 'b' -> "\b";
      case 't', '\t' -> "\t";
      case 'n' -> "\n";
      case 'v' -> "\u000b";
      case 'f' -> "\f";
      case 'r' -> "\r";
      case 'e' -> "\u001b";
      case 'N' -> "\u0085";
      case '_' -> "\u00a0";
      // The YAML parser currently rejects \L and \P; they stay mapped in case it starts accepting them.
      case 'L' -> "\u2028";
      case 'P' -> "\u2029";
      default -> String.valueOf(escape);
    };
  }

  @Nullable
  private static DecodedScalar align(String value, String decoded, List<TextRange> spans, TextRange origin) {
    var mapped = new ArrayList<TextRange>();
    int source = 0;
    int target = 0;
    while (target < value.length()) {
      if (Character.isWhitespace(value.charAt(target))) {
        int targetEnd = whitespaceEnd(value, target);
        int sourceEnd = whitespaceEnd(decoded, source);
        if (sourceEnd == source) {
          return null;
        }

        mapWhitespace(mapped, spans, target, targetEnd, source, sourceEnd);
        target = targetEnd;
        source = sourceEnd;
      } else {
        source = whitespaceEnd(decoded, source);
        if (source >= decoded.length() || value.charAt(target) != decoded.charAt(source)) {
          return null;
        }

        mapped.add(spans.get(source));
        source++;
        target++;
      }
    }

    return whitespaceEnd(decoded, source) == decoded.length() ? new DecodedScalar(value, List.copyOf(mapped), origin) : null;
  }

  private static int whitespaceEnd(String text, int start) {
    int end = start;
    while (end < text.length() && Character.isWhitespace(text.charAt(end))) {
      end++;
    }
    return end;
  }

  private static void mapWhitespace(List<TextRange> mapped, List<TextRange> spans, int target, int targetEnd, int source, int sourceEnd) {
    for (int i = target; i < targetEnd; i++) {
      int offset = source + (int) (((long) (i - target) * (sourceEnd - source)) / (targetEnd - target));
      mapped.add(spans.get(offset));
    }
  }
}
