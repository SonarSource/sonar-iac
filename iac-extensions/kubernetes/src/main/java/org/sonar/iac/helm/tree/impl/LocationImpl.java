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
package org.sonar.iac.helm.tree.impl;

import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.sonar.iac.common.api.tree.impl.TextPointer;
import org.sonar.iac.common.api.tree.impl.TextRange;
import org.sonar.iac.helm.tree.api.Location;

public class LocationImpl implements Location {

  private static final String NEW_LINE = "\\n\\r\\u2028\\u2029";
  private static final Pattern LINE_PATTERN = Pattern.compile("(?<lineContent>[^" + NEW_LINE + "]*+)(?<newLine>\\z|\\r\\n|[" + NEW_LINE + "])");
  private static final String LINE_CONTENT_GROUP = "lineContent";
  private static final String NEW_LINE_GROUP = "newLine";

  private final int position;

  private final int length;

  public LocationImpl(int position, int length) {
    this.position = position;
    this.length = length;
  }

  @Override
  public int position() {
    return position;
  }

  @Override
  public int length() {
    return length;
  }

  @Override
  public boolean equals(Object o) {
    if (this == o) {
      return true;
    }
    if (o == null || getClass() != o.getClass()) {
      return false;
    }
    var location = (LocationImpl) o;
    return position == location.position && length == location.length;
  }

  @Override
  public int hashCode() {
    return Objects.hash(position, length);
  }

  @Override
  public String toString() {
    return "LocationImpl{" +
      "position=" + position +
      ", length=" + length +
      '}';
  }

  public static Location fromTextRange(TextRange textRange, String text) {
    var startOffset = toPosition(textRange.start(), text);
    var endOffset = toPosition(textRange.end(), text);

    return new LocationImpl(startOffset, endOffset - startOffset);
  }

  private static int toPosition(TextPointer textPointer, String text) {
    var matcher = LINE_PATTERN.matcher(text);
    var positionCounter = 0;

    positionCounter = sumLineLengthsUntilLine(textPointer.line(), matcher);
    if (positionCounter == text.length()) {
      var message = String.format("Unable to calculate position from TextRange, line %s doesn't exist", textPointer.line());
      throw new IllegalArgumentException(message);
    }
    moveToNextLine(matcher);
    var lineContent = matcher.group(LINE_CONTENT_GROUP);
    var newLine = matcher.group(NEW_LINE_GROUP);
    var newLineLength = newLine.length();

    if (textPointer.lineOffset() > lineContent.length() + newLineLength) {
      var message = String.format("Unable to calculate position from TextRange, line offset %s is too big", textPointer.lineOffset());
      throw new IllegalArgumentException(message);
    }
    return positionCounter + textPointer.lineOffset();
  }

  private static int sumLineLengthsUntilLine(int lineNumber, Matcher matcher) {
    var positionCounter = 0;
    for (var i = 1; i < lineNumber; i++) {
      if (matcher.find()) {
        var lineContent = matcher.group(LINE_CONTENT_GROUP);
        var newLine = matcher.group(NEW_LINE_GROUP);
        var newLineLength = newLine.length();
        positionCounter = positionCounter + lineContent.length() + newLineLength;
      } else {
        var message = String.format("Unable to calculate position from TextRange, line number %s is too big", lineNumber);
        throw new IllegalArgumentException(message);
      }
    }
    return positionCounter;
  }

  private static void moveToNextLine(Matcher matcher) {
    if (!matcher.find()) {
      throw new IllegalArgumentException("Unable to calculate position from TextRange, no next line");
    }
  }

  public TextRange toTextRange(String sourceCode) {
    var start = toTextPointer(position, sourceCode);
    var end = toTextPointer(position + length, sourceCode);
    return new TextRange(start, end);
  }

  private static TextPointer toTextPointer(int position, String sourceCode) {
    if (position > sourceCode.length()) {
      // This can happen sometimes for weird special characters. The Go side returns a node with too great value of the `length` field.
      // Until this is fixed on the Go side, we just ignore it.
      // TODO SONARIAC-1522: Length of nodes of the Go AST should not exceed length of original text
      position = sourceCode.length();
    }

    var matcher = LINE_PATTERN.matcher(sourceCode);
    var result = findLineForPosition(matcher, position);
    if (!result.found()) {
      var message = String.format("The position %s is too big for text length %s", position, sourceCode.length());
      throw new IllegalArgumentException(message);
    }

    return new TextPointer(result.lineCounter(), position - result.positionCounter());
  }

  private static LineSearchResult findLineForPosition(Matcher matcher, int position) {
    var lineCounter = 1;
    var positionCounter = 0;

    while (matcher.find()) {
      var lineContent = matcher.group(LINE_CONTENT_GROUP);
      var newLine = matcher.group(NEW_LINE_GROUP);
      if (lineContent.isEmpty() && newLine.isEmpty()) {
        break;
      }

      var newPositionCounter = positionCounter + lineContent.length() + newLine.length();
      if (newPositionCounter >= position) {
        return lineForReachedPosition(lineCounter, positionCounter, newPositionCounter, position, newLine);
      }

      lineCounter++;
      positionCounter = newPositionCounter;
    }
    return new LineSearchResult(lineCounter, positionCounter, false);
  }

  private static LineSearchResult lineForReachedPosition(int lineCounter, int positionCounter, int newPositionCounter, int position, String newLine) {
    if (newPositionCounter == position && !newLine.isEmpty()) {
      return new LineSearchResult(lineCounter + 1, newPositionCounter, true);
    }
    return new LineSearchResult(lineCounter, positionCounter, true);
  }

  private record LineSearchResult(int lineCounter, int positionCounter, boolean found) {
  }
}
