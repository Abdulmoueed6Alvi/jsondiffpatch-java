/*
 * Copyright 2018 The diff-match-patch Authors (https://github.com/google/diff-match-patch).
 * Ported to Java from @dmsnell/diff-match-patch 1.1.0 (the JavaScript version
 * that jsondiffpatch uses) by Abdul Moueed Alvi, 2026.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License. You may obtain a copy
 * of the License at http://www.apache.org/licenses/LICENSE-2.0 (also in the
 * LICENSE-APACHE-2.0 file of this project). Unless required by applicable law or agreed
 * to in writing, software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions
 * and limitations under the License.
 */
package io.github.abdulmoueed6alvi.jsondiffpatch;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * diff-match-patch as jsondiffpatch uses it: patch_make, patch_toText,
 * patch_fromText and patch_apply, with the JavaScript version's settings and
 * results. Java strings are UTF-16, like JavaScript's, so offsets match.
 */
final class DiffMatchPatch {
    static final int DELETE = -1;
    static final int INSERT = 1;
    static final int EQUAL = 0;

    private static final double DIFF_TIMEOUT = 1.0;
    private static final int DIFF_EDIT_COST = 4;
    private static final double MATCH_THRESHOLD = 0.5;
    private static final int MATCH_DISTANCE = 1000;
    private static final double PATCH_DELETE_THRESHOLD = 0.5;
    private static final int PATCH_MARGIN = 4;
    private static final int MATCH_MAX_BITS = 32;

    static final class Diff {
        int op;
        String text;

        Diff(int op, String text) {
            this.op = op;
            this.text = text;
        }
    }

    static final class Patch {
        List<Diff> diffs = new ArrayList<>();
        int start1;
        int start2;
        int length1;
        int length2;

        @Override
        public String toString() {
            String coords1;
            if (length1 == 0) {
                coords1 = start1 + ",0";
            } else if (length1 == 1) {
                coords1 = Integer.toString(start1 + 1);
            } else {
                coords1 = (start1 + 1) + "," + length1;
            }
            String coords2;
            if (length2 == 0) {
                coords2 = start2 + ",0";
            } else if (length2 == 1) {
                coords2 = Integer.toString(start2 + 1);
            } else {
                coords2 = (start2 + 1) + "," + length2;
            }
            StringBuilder text = new StringBuilder("@@ -" + coords1 + " +" + coords2 + " @@\n");
            cleanupSplitSurrogates(diffs);
            for (Diff d : diffs) {
                char op = d.op == INSERT ? '+' : d.op == DELETE ? '-' : ' ';
                text.append(op).append(encodeURI(d.text)).append('\n');
            }
            return text.toString().replace("%20", " ");
        }
    }

    /** encodeURI threw (a lone surrogate) or decodeURI met a bad escape. */
    static final class UriException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        UriException() {
            super("URI malformed");
        }
    }

    // ------------------------------------------------------------ diff

    private static long now() {
        return System.currentTimeMillis();
    }

    List<Diff> diffMain(String text1, String text2, boolean checklines) {
        double deadline = now() + DIFF_TIMEOUT * 1000;
        return diffMain(text1, text2, checklines, deadline);
    }

    private List<Diff> diffMain(String text1, String text2, boolean checklines, double deadline) {
        if (text1.equals(text2)) {
            List<Diff> out = new ArrayList<>();
            if (!text1.isEmpty()) {
                out.add(new Diff(EQUAL, text1));
            }
            return out;
        }
        int commonlength = commonPrefix(text1, text2);
        String commonprefix = text1.substring(0, commonlength);
        text1 = text1.substring(commonlength);
        text2 = text2.substring(commonlength);

        commonlength = commonSuffix(text1, text2);
        String commonsuffix = text1.substring(text1.length() - commonlength);
        text1 = text1.substring(0, text1.length() - commonlength);
        text2 = text2.substring(0, text2.length() - commonlength);

        List<Diff> diffs = compute(text1, text2, checklines, deadline);
        if (!commonprefix.isEmpty()) {
            diffs.add(0, new Diff(EQUAL, commonprefix));
        }
        if (!commonsuffix.isEmpty()) {
            diffs.add(new Diff(EQUAL, commonsuffix));
        }
        cleanupMerge(diffs);
        return diffs;
    }

    private List<Diff> compute(String text1, String text2, boolean checklines, double deadline) {
        List<Diff> diffs = new ArrayList<>();
        if (text1.isEmpty()) {
            diffs.add(new Diff(INSERT, text2));
            return diffs;
        }
        if (text2.isEmpty()) {
            diffs.add(new Diff(DELETE, text1));
            return diffs;
        }
        String longtext = text1.length() > text2.length() ? text1 : text2;
        String shorttext = text1.length() > text2.length() ? text2 : text1;
        int i = longtext.indexOf(shorttext);
        if (i != -1) {
            int op = text1.length() > text2.length() ? DELETE : INSERT;
            diffs.add(new Diff(op, longtext.substring(0, i)));
            diffs.add(new Diff(EQUAL, shorttext));
            diffs.add(new Diff(op, longtext.substring(i + shorttext.length())));
            return diffs;
        }
        if (shorttext.length() == 1) {
            diffs.add(new Diff(DELETE, text1));
            diffs.add(new Diff(INSERT, text2));
            return diffs;
        }
        String[] hm = halfMatch(text1, text2);
        if (hm != null) {
            List<Diff> diffsA = diffMain(hm[0], hm[2], checklines, deadline);
            List<Diff> diffsB = diffMain(hm[1], hm[3], checklines, deadline);
            diffsA.add(new Diff(EQUAL, hm[4]));
            diffsA.addAll(diffsB);
            return diffsA;
        }
        if (checklines && text1.length() > 100 && text2.length() > 100) {
            return lineMode(text1, text2, deadline);
        }
        return bisect(text1, text2, deadline);
    }

    private List<Diff> lineMode(String text1, String text2, double deadline) {
        List<String> lineArray = new ArrayList<>();
        String[] chars = linesToChars(text1, text2, lineArray);
        List<Diff> diffs = diffMain(chars[0], chars[1], false, deadline);
        charsToLines(diffs, lineArray);
        cleanupSemantic(diffs);

        diffs.add(new Diff(EQUAL, ""));
        int pointer = 0;
        int countDelete = 0;
        int countInsert = 0;
        StringBuilder textDelete = new StringBuilder();
        StringBuilder textInsert = new StringBuilder();
        while (pointer < diffs.size()) {
            switch (diffs.get(pointer).op) {
                case INSERT:
                    countInsert++;
                    textInsert.append(diffs.get(pointer).text);
                    break;
                case DELETE:
                    countDelete++;
                    textDelete.append(diffs.get(pointer).text);
                    break;
                default:
                    if (countDelete >= 1 && countInsert >= 1) {
                        int from = pointer - countDelete - countInsert;
                        diffs.subList(from, from + countDelete + countInsert).clear();
                        pointer = from;
                        List<Diff> sub = diffMain(textDelete.toString(), textInsert.toString(), false, deadline);
                        diffs.addAll(pointer, sub);
                        pointer = pointer + sub.size();
                    }
                    countInsert = 0;
                    countDelete = 0;
                    textDelete.setLength(0);
                    textInsert.setLength(0);
                    break;
            }
            pointer++;
        }
        diffs.remove(diffs.size() - 1);
        return diffs;
    }

    private List<Diff> bisect(String text1, String text2, double deadline) {
        int text1Length = text1.length();
        int text2Length = text2.length();
        int maxD = (text1Length + text2Length + 1) / 2;
        int vOffset = maxD;
        int vLength = 2 * maxD;
        int[] v1 = new int[vLength];
        int[] v2 = new int[vLength];
        for (int x = 0; x < vLength; x++) {
            v1[x] = -1;
            v2[x] = -1;
        }
        v1[vOffset + 1] = 0;
        v2[vOffset + 1] = 0;
        int delta = text1Length - text2Length;
        boolean front = delta % 2 != 0;
        int k1start = 0;
        int k1end = 0;
        int k2start = 0;
        int k2end = 0;
        for (int d = 0; d < maxD; d++) {
            if (now() > deadline) {
                break;
            }
            for (int k1 = -d + k1start; k1 <= d - k1end; k1 += 2) {
                int k1Offset = vOffset + k1;
                int x1;
                if (k1 == -d || (k1 != d && v1[k1Offset - 1] < v1[k1Offset + 1])) {
                    x1 = v1[k1Offset + 1];
                } else {
                    x1 = v1[k1Offset - 1] + 1;
                }
                int y1 = x1 - k1;
                while (x1 < text1Length && y1 < text2Length && text1.charAt(x1) == text2.charAt(y1)) {
                    x1++;
                    y1++;
                }
                v1[k1Offset] = x1;
                if (x1 > text1Length) {
                    k1end += 2;
                } else if (y1 > text2Length) {
                    k1start += 2;
                } else if (front) {
                    int k2Offset = vOffset + delta - k1;
                    if (k2Offset >= 0 && k2Offset < vLength && v2[k2Offset] != -1) {
                        int x2 = text1Length - v2[k2Offset];
                        if (x1 >= x2) {
                            return bisectSplit(text1, text2, x1, y1, deadline);
                        }
                    }
                }
            }
            for (int k2 = -d + k2start; k2 <= d - k2end; k2 += 2) {
                int k2Offset = vOffset + k2;
                int x2;
                if (k2 == -d || (k2 != d && v2[k2Offset - 1] < v2[k2Offset + 1])) {
                    x2 = v2[k2Offset + 1];
                } else {
                    x2 = v2[k2Offset - 1] + 1;
                }
                int y2 = x2 - k2;
                while (x2 < text1Length && y2 < text2Length
                    && text1.charAt(text1Length - x2 - 1) == text2.charAt(text2Length - y2 - 1)) {
                    x2++;
                    y2++;
                }
                v2[k2Offset] = x2;
                if (x2 > text1Length) {
                    k2end += 2;
                } else if (y2 > text2Length) {
                    k2start += 2;
                } else if (!front) {
                    int k1Offset = vOffset + delta - k2;
                    if (k1Offset >= 0 && k1Offset < vLength && v1[k1Offset] != -1) {
                        int x1 = v1[k1Offset];
                        int y1 = vOffset + x1 - k1Offset;
                        x2 = text1Length - x2;
                        if (x1 >= x2) {
                            return bisectSplit(text1, text2, x1, y1, deadline);
                        }
                    }
                }
            }
        }
        List<Diff> diffs = new ArrayList<>();
        diffs.add(new Diff(DELETE, text1));
        diffs.add(new Diff(INSERT, text2));
        return diffs;
    }

    private List<Diff> bisectSplit(String text1, String text2, int x, int y, double deadline) {
        List<Diff> diffs = diffMain(text1.substring(0, x), text2.substring(0, y), false, deadline);
        diffs.addAll(diffMain(text1.substring(x), text2.substring(y), false, deadline));
        return diffs;
    }

    private static String[] linesToChars(String text1, String text2, List<String> lineArray) {
        Map<String, Integer> lineHash = new HashMap<>();
        lineArray.add("");
        String chars1 = linesToCharsMunge(text1, lineArray, lineHash, 40000);
        String chars2 = linesToCharsMunge(text2, lineArray, lineHash, 65535);
        return new String[] {chars1, chars2};
    }

    private static String linesToCharsMunge(String text, List<String> lineArray, Map<String, Integer> lineHash, int maxLines) {
        StringBuilder chars = new StringBuilder();
        int lineStart = 0;
        int lineEnd = -1;
        while (lineEnd < text.length() - 1) {
            lineEnd = text.indexOf('\n', lineStart);
            if (lineEnd == -1) {
                lineEnd = text.length() - 1;
            }
            String line = text.substring(lineStart, lineEnd + 1);
            Integer known = lineHash.get(line);
            if (known != null) {
                chars.append((char) known.intValue());
            } else {
                if (lineArray.size() == maxLines) {
                    line = text.substring(lineStart);
                    lineEnd = text.length();
                }
                chars.append((char) lineArray.size());
                // JavaScript keeps the lines in a plain object, where "__proto__" can't be a key.
                if (!line.equals("__proto__")) {
                    lineHash.put(line, lineArray.size());
                }
                lineArray.add(line);
            }
            lineStart = lineEnd + 1;
        }
        return chars.toString();
    }

    private static void charsToLines(List<Diff> diffs, List<String> lineArray) {
        for (Diff d : diffs) {
            StringBuilder text = new StringBuilder();
            for (int j = 0; j < d.text.length(); j++) {
                text.append(lineArray.get(d.text.charAt(j)));
            }
            d.text = text.toString();
        }
    }

    static int commonPrefix(String text1, String text2) {
        if (text1.isEmpty() || text2.isEmpty() || text1.charAt(0) != text2.charAt(0)) {
            return 0;
        }
        int n = Math.min(text1.length(), text2.length());
        for (int i = 0; i < n; i++) {
            if (text1.charAt(i) != text2.charAt(i)) {
                return i;
            }
        }
        return n;
    }

    static int commonSuffix(String text1, String text2) {
        int l1 = text1.length();
        int l2 = text2.length();
        if (l1 == 0 || l2 == 0 || text1.charAt(l1 - 1) != text2.charAt(l2 - 1)) {
            return 0;
        }
        int n = Math.min(l1, l2);
        for (int i = 1; i <= n; i++) {
            if (text1.charAt(l1 - i) != text2.charAt(l2 - i)) {
                return i - 1;
            }
        }
        return n;
    }

    private static int commonOverlap(String text1, String text2) {
        int text1Length = text1.length();
        int text2Length = text2.length();
        if (text1Length == 0 || text2Length == 0) {
            return 0;
        }
        if (text1Length > text2Length) {
            text1 = text1.substring(text1Length - text2Length);
        } else if (text1Length < text2Length) {
            text2 = text2.substring(0, text1Length);
        }
        int textLength = Math.min(text1Length, text2Length);
        if (text1.equals(text2)) {
            return textLength;
        }
        int best = 0;
        int length = 1;
        while (true) {
            String pattern = text1.substring(textLength - length);
            int found = text2.indexOf(pattern);
            if (found == -1) {
                return best;
            }
            length += found;
            if (found == 0 || text1.substring(textLength - length).equals(text2.substring(0, length))) {
                best = length;
                length++;
            }
        }
    }

    private String[] halfMatch(String text1, String text2) {
        String longtext = text1.length() > text2.length() ? text1 : text2;
        String shorttext = text1.length() > text2.length() ? text2 : text1;
        if (longtext.length() < 4 || shorttext.length() * 2 < longtext.length()) {
            return null;
        }
        String[] hm1 = halfMatchI(longtext, shorttext, (longtext.length() + 3) / 4);
        String[] hm2 = halfMatchI(longtext, shorttext, (longtext.length() + 1) / 2);
        String[] hm;
        if (hm1 == null && hm2 == null) {
            return null;
        } else if (hm2 == null) {
            hm = hm1;
        } else if (hm1 == null) {
            hm = hm2;
        } else {
            hm = hm1[4].length() > hm2[4].length() ? hm1 : hm2;
        }
        if (text1.length() > text2.length()) {
            return new String[] {hm[0], hm[1], hm[2], hm[3], hm[4]};
        }
        return new String[] {hm[2], hm[3], hm[0], hm[1], hm[4]};
    }

    private static String[] halfMatchI(String longtext, String shorttext, int i) {
        String seed = longtext.substring(i, i + longtext.length() / 4);
        int j = -1;
        String bestCommon = "";
        String bestLongtextA = "";
        String bestLongtextB = "";
        String bestShorttextA = "";
        String bestShorttextB = "";
        while ((j = shorttext.indexOf(seed, j + 1)) != -1) {
            int prefixLength = commonPrefix(longtext.substring(i), shorttext.substring(j));
            int suffixLength = commonSuffix(longtext.substring(0, i), shorttext.substring(0, j));
            if (bestCommon.length() < suffixLength + prefixLength) {
                bestCommon = shorttext.substring(j - suffixLength, j) + shorttext.substring(j, j + prefixLength);
                bestLongtextA = longtext.substring(0, i - suffixLength);
                bestLongtextB = longtext.substring(i + prefixLength);
                bestShorttextA = shorttext.substring(0, j - suffixLength);
                bestShorttextB = shorttext.substring(j + prefixLength);
            }
        }
        if (bestCommon.length() * 2 >= longtext.length()) {
            return new String[] {bestLongtextA, bestLongtextB, bestShorttextA, bestShorttextB, bestCommon};
        }
        return null;
    }

    /**
     * The stack of equality indices in diff_cleanupSemantic and
     * diff_cleanupEfficiency. The JavaScript code can take its length below
     * zero and then store at index -1, -2, ... (ordinary properties of the
     * array) and read them back, so those slots exist here too.
     */
    private static final class Slots {
        private final Map<Integer, Integer> items = new HashMap<>();

        int get(int i) {
            Integer v = items.get(i);
            return v == null ? 0 : v;
        }

        void set(int i, int v) {
            items.put(i, v);
        }
    }

    void cleanupSemantic(List<Diff> diffs) {
        boolean changes = false;
        Slots equalities = new Slots();
        int equalitiesLength = 0;
        String lastEquality = null;
        int pointer = 0;
        int lengthInsertions1 = 0;
        int lengthDeletions1 = 0;
        int lengthInsertions2 = 0;
        int lengthDeletions2 = 0;
        while (pointer < diffs.size()) {
            Diff d = diffs.get(pointer);
            if (d.op == EQUAL) {
                equalities.set(equalitiesLength++, pointer);
                lengthInsertions1 = lengthInsertions2;
                lengthDeletions1 = lengthDeletions2;
                lengthInsertions2 = 0;
                lengthDeletions2 = 0;
                lastEquality = d.text;
            } else {
                if (d.op == INSERT) {
                    lengthInsertions2 += d.text.length();
                } else {
                    lengthDeletions2 += d.text.length();
                }
                if (lastEquality != null && !lastEquality.isEmpty()
                    && lastEquality.length() <= Math.max(lengthInsertions1, lengthDeletions1)
                    && lastEquality.length() <= Math.max(lengthInsertions2, lengthDeletions2)) {
                    int at = equalities.get(equalitiesLength - 1);
                    diffs.add(at, new Diff(DELETE, lastEquality));
                    diffs.get(at + 1).op = INSERT;
                    equalitiesLength -= 2;
                    pointer = equalitiesLength > 0 ? equalities.get(equalitiesLength - 1) : -1;
                    lengthInsertions1 = 0;
                    lengthDeletions1 = 0;
                    lengthInsertions2 = 0;
                    lengthDeletions2 = 0;
                    lastEquality = null;
                    changes = true;
                }
            }
            pointer++;
        }
        if (changes) {
            cleanupMerge(diffs);
        }
        cleanupSemanticLossless(diffs);

        pointer = 1;
        while (pointer < diffs.size()) {
            if (diffs.get(pointer - 1).op == DELETE && diffs.get(pointer).op == INSERT) {
                String deletion = diffs.get(pointer - 1).text;
                String insertion = diffs.get(pointer).text;
                int overlapLength1 = commonOverlap(deletion, insertion);
                int overlapLength2 = commonOverlap(insertion, deletion);
                if (overlapLength1 >= overlapLength2) {
                    if (overlapLength1 >= deletion.length() / 2.0 || overlapLength1 >= insertion.length() / 2.0) {
                        diffs.add(pointer, new Diff(EQUAL, insertion.substring(0, overlapLength1)));
                        diffs.get(pointer - 1).text = deletion.substring(0, deletion.length() - overlapLength1);
                        diffs.get(pointer + 1).text = insertion.substring(overlapLength1);
                        pointer++;
                    }
                } else {
                    if (overlapLength2 >= deletion.length() / 2.0 || overlapLength2 >= insertion.length() / 2.0) {
                        diffs.add(pointer, new Diff(EQUAL, deletion.substring(0, overlapLength2)));
                        diffs.get(pointer - 1).op = INSERT;
                        diffs.get(pointer - 1).text = insertion.substring(0, insertion.length() - overlapLength2);
                        diffs.get(pointer + 1).op = DELETE;
                        diffs.get(pointer + 1).text = deletion.substring(overlapLength2);
                        pointer++;
                    }
                }
                pointer++;
            }
            pointer++;
        }
    }

    private static boolean isAlphaNumeric(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
    }

    /** JavaScript's \s. */
    private static boolean isSpace(char c) {
        switch (c) {
            case '\t': case '\n': case 0x0B: case '\f': case '\r': case ' ':
            case 0xA0: case 0x1680: case 0x2028: case 0x2029: case 0x202F:
            case 0x205F: case 0x3000: case 0xFEFF:
                return true;
            default:
                return c >= 0x2000 && c <= 0x200A;
        }
    }

    private static boolean blanklineEnd(String s) {
        // /\n\r?\n$/
        int n = s.length();
        if (n < 2 || s.charAt(n - 1) != '\n') {
            return false;
        }
        if (s.charAt(n - 2) == '\n') {
            return true;
        }
        return n >= 3 && s.charAt(n - 2) == '\r' && s.charAt(n - 3) == '\n';
    }

    private static boolean blanklineStart(String s) {
        // /^\r?\n\r?\n/
        int i = 0;
        if (i < s.length() && s.charAt(i) == '\r') {
            i++;
        }
        if (i >= s.length() || s.charAt(i) != '\n') {
            return false;
        }
        i++;
        if (i < s.length() && s.charAt(i) == '\r') {
            i++;
        }
        return i < s.length() && s.charAt(i) == '\n';
    }

    private static int semanticScore(String one, String two) {
        if (one.isEmpty() || two.isEmpty()) {
            return 6;
        }
        char char1 = one.charAt(one.length() - 1);
        char char2 = two.charAt(0);
        boolean nonAlphaNumeric1 = !isAlphaNumeric(char1);
        boolean nonAlphaNumeric2 = !isAlphaNumeric(char2);
        boolean whitespace1 = nonAlphaNumeric1 && isSpace(char1);
        boolean whitespace2 = nonAlphaNumeric2 && isSpace(char2);
        boolean lineBreak1 = whitespace1 && (char1 == '\r' || char1 == '\n');
        boolean lineBreak2 = whitespace2 && (char2 == '\r' || char2 == '\n');
        boolean blankLine1 = lineBreak1 && blanklineEnd(one);
        boolean blankLine2 = lineBreak2 && blanklineStart(two);
        if (blankLine1 || blankLine2) {
            return 5;
        } else if (lineBreak1 || lineBreak2) {
            return 4;
        } else if (nonAlphaNumeric1 && !whitespace1 && whitespace2) {
            return 3;
        } else if (whitespace1 || whitespace2) {
            return 2;
        } else if (nonAlphaNumeric1 || nonAlphaNumeric2) {
            return 1;
        }
        return 0;
    }

    void cleanupSemanticLossless(List<Diff> diffs) {
        int pointer = 1;
        while (pointer < diffs.size() - 1) {
            if (diffs.get(pointer - 1).op == EQUAL && diffs.get(pointer + 1).op == EQUAL) {
                String equality1 = diffs.get(pointer - 1).text;
                String edit = diffs.get(pointer).text;
                String equality2 = diffs.get(pointer + 1).text;

                int commonOffset = commonSuffix(equality1, edit);
                if (commonOffset != 0) {
                    String commonString = edit.substring(edit.length() - commonOffset);
                    equality1 = equality1.substring(0, equality1.length() - commonOffset);
                    edit = commonString + edit.substring(0, edit.length() - commonOffset);
                    equality2 = commonString + equality2;
                }

                String bestEquality1 = equality1;
                String bestEdit = edit;
                String bestEquality2 = equality2;
                int bestScore = semanticScore(equality1, edit) + semanticScore(edit, equality2);
                while (!edit.isEmpty() && !equality2.isEmpty() && edit.charAt(0) == equality2.charAt(0)) {
                    equality1 += edit.charAt(0);
                    edit = edit.substring(1) + equality2.charAt(0);
                    equality2 = equality2.substring(1);
                    int score = semanticScore(equality1, edit) + semanticScore(edit, equality2);
                    if (score >= bestScore) {
                        bestScore = score;
                        bestEquality1 = equality1;
                        bestEdit = edit;
                        bestEquality2 = equality2;
                    }
                }

                if (!diffs.get(pointer - 1).text.equals(bestEquality1)) {
                    if (!bestEquality1.isEmpty()) {
                        diffs.get(pointer - 1).text = bestEquality1;
                    } else {
                        diffs.remove(pointer - 1);
                        pointer--;
                    }
                    diffs.get(pointer).text = bestEdit;
                    if (!bestEquality2.isEmpty()) {
                        diffs.get(pointer + 1).text = bestEquality2;
                    } else {
                        diffs.remove(pointer + 1);
                        pointer--;
                    }
                }
            }
            pointer++;
        }
    }

    void cleanupEfficiency(List<Diff> diffs) {
        boolean changes = false;
        Slots equalities = new Slots();
        int equalitiesLength = 0;
        String lastEquality = null;
        int pointer = 0;
        boolean preIns = false;
        boolean preDel = false;
        boolean postIns = false;
        boolean postDel = false;
        while (pointer < diffs.size()) {
            Diff d = diffs.get(pointer);
            if (d.op == EQUAL) {
                if (d.text.length() < DIFF_EDIT_COST && (postIns || postDel)) {
                    equalities.set(equalitiesLength++, pointer);
                    preIns = postIns;
                    preDel = postDel;
                    lastEquality = d.text;
                } else {
                    equalitiesLength = 0;
                    lastEquality = null;
                }
                postIns = false;
                postDel = false;
            } else {
                if (d.op == DELETE) {
                    postDel = true;
                } else {
                    postIns = true;
                }
                int count = (preIns ? 1 : 0) + (preDel ? 1 : 0) + (postIns ? 1 : 0) + (postDel ? 1 : 0);
                if (lastEquality != null && !lastEquality.isEmpty()
                    && ((preIns && preDel && postIns && postDel)
                        || (lastEquality.length() < DIFF_EDIT_COST / 2.0 && count == 3))) {
                    int at = equalities.get(equalitiesLength - 1);
                    diffs.add(at, new Diff(DELETE, lastEquality));
                    diffs.get(at + 1).op = INSERT;
                    equalitiesLength--;
                    lastEquality = null;
                    if (preIns && preDel) {
                        postIns = true;
                        postDel = true;
                        equalitiesLength = 0;
                    } else {
                        equalitiesLength--;
                        pointer = equalitiesLength > 0 ? equalities.get(equalitiesLength - 1) : -1;
                        postIns = false;
                        postDel = false;
                    }
                    changes = true;
                }
            }
            pointer++;
        }
        if (changes) {
            cleanupMerge(diffs);
        }
    }

    void cleanupMerge(List<Diff> diffs) {
        diffs.add(new Diff(EQUAL, ""));
        int pointer = 0;
        int countDelete = 0;
        int countInsert = 0;
        String textDelete = "";
        String textInsert = "";
        int commonlength;
        while (pointer < diffs.size()) {
            Diff d = diffs.get(pointer);
            switch (d.op) {
                case INSERT:
                    countInsert++;
                    textInsert += d.text;
                    pointer++;
                    break;
                case DELETE:
                    countDelete++;
                    textDelete += d.text;
                    pointer++;
                    break;
                default:
                    if (countDelete + countInsert > 1) {
                        if (countDelete != 0 && countInsert != 0) {
                            commonlength = commonPrefix(textInsert, textDelete);
                            if (commonlength != 0) {
                                int before = pointer - countDelete - countInsert - 1;
                                if (before >= 0 && diffs.get(before).op == EQUAL) {
                                    diffs.get(before).text += textInsert.substring(0, commonlength);
                                } else {
                                    diffs.add(0, new Diff(EQUAL, textInsert.substring(0, commonlength)));
                                    pointer++;
                                }
                                textInsert = textInsert.substring(commonlength);
                                textDelete = textDelete.substring(commonlength);
                            }
                            commonlength = commonSuffix(textInsert, textDelete);
                            if (commonlength != 0) {
                                diffs.get(pointer).text = textInsert.substring(textInsert.length() - commonlength)
                                    + diffs.get(pointer).text;
                                textInsert = textInsert.substring(0, textInsert.length() - commonlength);
                                textDelete = textDelete.substring(0, textDelete.length() - commonlength);
                            }
                        }
                        pointer -= countDelete + countInsert;
                        diffs.subList(pointer, pointer + countDelete + countInsert).clear();
                        if (!textDelete.isEmpty()) {
                            diffs.add(pointer, new Diff(DELETE, textDelete));
                            pointer++;
                        }
                        if (!textInsert.isEmpty()) {
                            diffs.add(pointer, new Diff(INSERT, textInsert));
                            pointer++;
                        }
                        pointer++;
                    } else if (pointer != 0 && diffs.get(pointer - 1).op == EQUAL) {
                        diffs.get(pointer - 1).text += d.text;
                        diffs.remove(pointer);
                    } else {
                        pointer++;
                    }
                    countInsert = 0;
                    countDelete = 0;
                    textDelete = "";
                    textInsert = "";
                    break;
            }
        }
        if (diffs.get(diffs.size() - 1).text.isEmpty()) {
            diffs.remove(diffs.size() - 1);
        }

        boolean changes = false;
        pointer = 1;
        while (pointer < diffs.size() - 1) {
            Diff prev = diffs.get(pointer - 1);
            Diff cur = diffs.get(pointer);
            Diff next = diffs.get(pointer + 1);
            if (prev.op == EQUAL && next.op == EQUAL) {
                if (cur.text.endsWith(prev.text) && cur.text.length() >= prev.text.length()) {
                    cur.text = prev.text + cur.text.substring(0, cur.text.length() - prev.text.length());
                    next.text = prev.text + next.text;
                    diffs.remove(pointer - 1);
                    changes = true;
                } else if (cur.text.startsWith(next.text)) {
                    prev.text += next.text;
                    cur.text = cur.text.substring(next.text.length()) + next.text;
                    diffs.remove(pointer + 1);
                    changes = true;
                }
            }
            pointer++;
        }
        if (changes) {
            cleanupMerge(diffs);
        }
    }

    static List<Diff> cleanupSplitSurrogates(List<Diff> diffs) {
        char lastEnd = 0;
        for (int x = 0; x < diffs.size(); x++) {
            Diff thisDiff = diffs.get(x);
            if (thisDiff.text.isEmpty()) {
                diffs.remove(x--);
                continue;
            }
            char thisTop = thisDiff.text.charAt(0);
            char thisEnd = thisDiff.text.charAt(thisDiff.text.length() - 1);
            if (Character.isHighSurrogate(thisEnd)) {
                lastEnd = thisEnd;
                thisDiff.text = thisDiff.text.substring(0, thisDiff.text.length() - 1);
            }
            if (lastEnd != 0 && Character.isHighSurrogate(lastEnd) && Character.isLowSurrogate(thisTop)) {
                thisDiff.text = lastEnd + thisDiff.text;
            }
            if (thisDiff.text.isEmpty()) {
                diffs.remove(x--);
            }
        }
        return diffs;
    }

    private static int xIndex(List<Diff> diffs, int loc) {
        int chars1 = 0;
        int chars2 = 0;
        int lastChars1 = 0;
        int lastChars2 = 0;
        int x;
        for (x = 0; x < diffs.size(); x++) {
            Diff d = diffs.get(x);
            if (d.op != INSERT) {
                chars1 += d.text.length();
            }
            if (d.op != DELETE) {
                chars2 += d.text.length();
            }
            if (chars1 > loc) {
                break;
            }
            lastChars1 = chars1;
            lastChars2 = chars2;
        }
        if (diffs.size() != x && diffs.get(x).op == DELETE) {
            return lastChars2;
        }
        return lastChars2 + (loc - lastChars1);
    }

    private static String text1(List<Diff> diffs) {
        StringBuilder b = new StringBuilder();
        for (Diff d : diffs) {
            if (d.op != INSERT) {
                b.append(d.text);
            }
        }
        return b.toString();
    }

    private static String text2(List<Diff> diffs) {
        StringBuilder b = new StringBuilder();
        for (Diff d : diffs) {
            if (d.op != DELETE) {
                b.append(d.text);
            }
        }
        return b.toString();
    }

    private static int levenshtein(List<Diff> diffs) {
        int levenshtein = 0;
        int insertions = 0;
        int deletions = 0;
        for (Diff d : diffs) {
            switch (d.op) {
                case INSERT:
                    insertions += d.text.length();
                    break;
                case DELETE:
                    deletions += d.text.length();
                    break;
                default:
                    levenshtein += Math.max(insertions, deletions);
                    insertions = 0;
                    deletions = 0;
                    break;
            }
        }
        return levenshtein + Math.max(insertions, deletions);
    }

    // ------------------------------------------------------------ match

    private int matchMain(String text, String pattern, int loc) {
        loc = Math.max(0, Math.min(loc, text.length()));
        if (text.equals(pattern)) {
            return 0;
        } else if (text.isEmpty()) {
            return -1;
        } else if (loc + pattern.length() <= text.length() && text.startsWith(pattern, loc)) {
            return loc;
        } else if (loc + pattern.length() > text.length() && text.substring(loc).equals(pattern)) {
            return loc;
        }
        return matchBitap(text, pattern, loc);
    }

    private static double bitapScore(int e, int x, int loc, String pattern) {
        double accuracy = (double) e / pattern.length();
        int proximity = Math.abs(loc - x);
        return accuracy + ((double) proximity / MATCH_DISTANCE);
    }

    private static int at(int[] a, int i) {
        return a != null && i >= 0 && i < a.length ? a[i] : 0;
    }

    private int matchBitap(String text, String pattern, int loc) {
        if (pattern.length() > MATCH_MAX_BITS) {
            throw new IllegalStateException("Pattern too long for this browser.");
        }
        Map<Character, Integer> s = matchAlphabet(pattern);
        double scoreThreshold = MATCH_THRESHOLD;
        int bestLoc = text.indexOf(pattern, loc);
        if (bestLoc != -1) {
            scoreThreshold = Math.min(bitapScore(0, bestLoc, loc, pattern), scoreThreshold);
            bestLoc = lastIndexOf(text, pattern, loc + pattern.length());
            if (bestLoc != -1) {
                scoreThreshold = Math.min(bitapScore(0, bestLoc, loc, pattern), scoreThreshold);
            }
        }
        int matchmask = 1 << (pattern.length() - 1);
        bestLoc = -1;

        int binMin;
        int binMid;
        int binMax = pattern.length() + text.length();
        int[] lastRd = null;
        for (int d = 0; d < pattern.length(); d++) {
            binMin = 0;
            binMid = binMax;
            while (binMin < binMid) {
                if (bitapScore(d, loc + binMid, loc, pattern) <= scoreThreshold) {
                    binMin = binMid;
                } else {
                    binMax = binMid;
                }
                binMid = (binMax - binMin) / 2 + binMin;
            }
            binMax = binMid;
            int start = Math.max(1, loc - binMid + 1);
            int finish = Math.min(loc + binMid, text.length()) + pattern.length();

            int[] rd = new int[finish + 2];
            rd[finish + 1] = (1 << d) - 1;
            for (int j = finish; j >= start; j--) {
                int charMatch = 0;
                if (j - 1 < text.length()) {
                    Integer m = s.get(text.charAt(j - 1));
                    charMatch = m == null ? 0 : m;
                }
                if (d == 0) {
                    rd[j] = ((rd[j + 1] << 1) | 1) & charMatch;
                } else {
                    rd[j] = (((rd[j + 1] << 1) | 1) & charMatch)
                        | (((at(lastRd, j + 1) | at(lastRd, j)) << 1) | 1)
                        | at(lastRd, j + 1);
                }
                if ((rd[j] & matchmask) != 0) {
                    double score = bitapScore(d, j - 1, loc, pattern);
                    if (score <= scoreThreshold) {
                        scoreThreshold = score;
                        bestLoc = j - 1;
                        if (bestLoc > loc) {
                            start = Math.max(1, 2 * loc - bestLoc);
                        } else {
                            break;
                        }
                    }
                }
            }
            if (bitapScore(d + 1, loc, loc, pattern) > scoreThreshold) {
                break;
            }
            lastRd = rd;
        }
        return bestLoc;
    }

    /** String.prototype.lastIndexOf with JavaScript's clamping of the position. */
    private static int lastIndexOf(String text, String pattern, int from) {
        return text.lastIndexOf(pattern, Math.max(0, Math.min(from, text.length())));
    }

    private static Map<Character, Integer> matchAlphabet(String pattern) {
        Map<Character, Integer> s = new HashMap<>();
        for (int i = 0; i < pattern.length(); i++) {
            s.put(pattern.charAt(i), 0);
        }
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            s.put(c, s.get(c) | (1 << (pattern.length() - i - 1)));
        }
        return s;
    }

    // ------------------------------------------------------------ patch

    private static void addContext(Patch patch, String text) {
        if (text.isEmpty()) {
            return;
        }
        String pattern = substring(text, patch.start2, patch.start2 + patch.length1);
        int padding = 0;
        while (text.indexOf(pattern) != text.lastIndexOf(pattern)
            && pattern.length() < MATCH_MAX_BITS - PATCH_MARGIN - PATCH_MARGIN) {
            padding += PATCH_MARGIN;
            pattern = substring(text, patch.start2 - padding, patch.start2 + patch.length1 + padding);
        }
        padding += PATCH_MARGIN;

        if (patch.start2 - padding > 0 && patch.start2 - padding < text.length()
            && Character.isLowSurrogate(text.charAt(patch.start2 - padding))) {
            padding++;
        }
        String prefix = substring(text, patch.start2 - padding, patch.start2);
        if (!prefix.isEmpty()) {
            patch.diffs.add(0, new Diff(EQUAL, prefix));
        }
        int end = patch.start2 + patch.length1 + padding;
        if (end < text.length() && end >= 0 && Character.isHighSurrogate(text.charAt(end))) {
            padding++;
        }
        String suffix = substring(text, patch.start2 + patch.length1, patch.start2 + patch.length1 + padding);
        if (!suffix.isEmpty()) {
            patch.diffs.add(new Diff(EQUAL, suffix));
        }
        patch.start1 -= prefix.length();
        patch.start2 -= prefix.length();
        patch.length1 += prefix.length() + suffix.length();
        patch.length2 += prefix.length() + suffix.length();
    }

    /** String.prototype.substring: negative indices are 0, too-large ones the length, swapped when reversed. */
    private static String substring(String s, int start, int end) {
        int a = Math.max(0, Math.min(start, s.length()));
        int b = Math.max(0, Math.min(end, s.length()));
        return a <= b ? s.substring(a, b) : s.substring(b, a);
    }

    List<Patch> patchMake(String text1, String text2) {
        List<Diff> diffs = diffMain(text1, text2, true);
        if (diffs.size() > 2) {
            cleanupSemantic(diffs);
            cleanupEfficiency(diffs);
        }
        List<Patch> patches = new ArrayList<>();
        if (diffs.isEmpty()) {
            return patches;
        }
        diffs = cleanupSplitSurrogates(diffs);
        Patch patch = new Patch();
        int patchDiffLength = 0;
        int charCount1 = 0;
        int charCount2 = 0;
        String prepatchText = text1;
        String postpatchText = text1;
        for (int x = 0; x < diffs.size(); x++) {
            Diff d = diffs.get(x);
            int diffType = d.op;
            String diffText = d.text;
            if (patchDiffLength == 0 && diffType != EQUAL) {
                patch.start1 = charCount1;
                patch.start2 = charCount2;
            }
            switch (diffType) {
                case INSERT:
                    patch.diffs.add(d);
                    patchDiffLength++;
                    patch.length2 += diffText.length();
                    postpatchText = substring(postpatchText, 0, charCount2) + diffText
                        + substring(postpatchText, charCount2, postpatchText.length());
                    break;
                case DELETE:
                    patch.length1 += diffText.length();
                    patch.diffs.add(d);
                    patchDiffLength++;
                    postpatchText = substring(postpatchText, 0, charCount2)
                        + substring(postpatchText, charCount2 + diffText.length(), postpatchText.length());
                    break;
                default:
                    if (diffText.length() <= 2 * PATCH_MARGIN && patchDiffLength != 0 && diffs.size() != x + 1) {
                        patch.diffs.add(d);
                        patchDiffLength++;
                        patch.length1 += diffText.length();
                        patch.length2 += diffText.length();
                    } else if (diffText.length() >= 2 * PATCH_MARGIN) {
                        if (patchDiffLength != 0) {
                            addContext(patch, prepatchText);
                            patches.add(patch);
                            patch = new Patch();
                            patchDiffLength = 0;
                            prepatchText = postpatchText;
                            charCount1 = charCount2;
                        }
                    }
                    break;
            }
            if (diffType != INSERT) {
                charCount1 += diffText.length();
            }
            if (diffType != DELETE) {
                charCount2 += diffText.length();
            }
        }
        if (patchDiffLength != 0) {
            addContext(patch, prepatchText);
            patches.add(patch);
        }
        return patches;
    }

    private static List<Patch> deepCopy(List<Patch> patches) {
        List<Patch> out = new ArrayList<>();
        for (Patch p : patches) {
            Patch c = new Patch();
            for (Diff d : p.diffs) {
                c.diffs.add(new Diff(d.op, d.text));
            }
            c.start1 = p.start1;
            c.start2 = p.start2;
            c.length1 = p.length1;
            c.length2 = p.length2;
            out.add(c);
        }
        return out;
    }

    /** patch_apply: the new text and, for each patch, whether it applied. */
    Object[] patchApply(List<Patch> patches, String text) {
        if (patches.isEmpty()) {
            return new Object[] {text, new boolean[0]};
        }
        patches = deepCopy(patches);
        String nullPadding = addPadding(patches);
        text = nullPadding + text + nullPadding;
        splitMax(patches);
        int delta = 0;
        boolean[] results = new boolean[patches.size()];
        for (int x = 0; x < patches.size(); x++) {
            Patch p = patches.get(x);
            int expectedLoc = p.start2 + delta;
            String text1 = text1(p.diffs);
            int startLoc;
            int endLoc = -1;
            if (text1.length() > MATCH_MAX_BITS) {
                startLoc = matchMain(text, text1.substring(0, MATCH_MAX_BITS), expectedLoc);
                if (startLoc != -1) {
                    endLoc = matchMain(text, text1.substring(text1.length() - MATCH_MAX_BITS),
                        expectedLoc + text1.length() - MATCH_MAX_BITS);
                    if (endLoc == -1 || startLoc >= endLoc) {
                        startLoc = -1;
                    }
                }
            } else {
                startLoc = matchMain(text, text1, expectedLoc);
            }
            if (startLoc == -1) {
                results[x] = false;
                delta -= p.length2 - p.length1;
            } else {
                results[x] = true;
                delta = startLoc - expectedLoc;
                String text2;
                if (endLoc == -1) {
                    text2 = substring(text, startLoc, startLoc + text1.length());
                } else {
                    text2 = substring(text, startLoc, endLoc + MATCH_MAX_BITS);
                }
                if (text1.equals(text2)) {
                    text = substring(text, 0, startLoc) + text2(p.diffs)
                        + substring(text, startLoc + text1.length(), text.length());
                } else {
                    List<Diff> diffs = diffMain(text1, text2, false);
                    if (text1.length() > MATCH_MAX_BITS
                        && (double) levenshtein(diffs) / text1.length() > PATCH_DELETE_THRESHOLD) {
                        results[x] = false;
                    } else {
                        cleanupSemanticLossless(diffs);
                        int index1 = 0;
                        int index2 = 0;
                        for (Diff mod : p.diffs) {
                            if (mod.op != EQUAL) {
                                index2 = xIndex(diffs, index1);
                            }
                            if (mod.op == INSERT) {
                                text = substring(text, 0, startLoc + index2) + mod.text
                                    + substring(text, startLoc + index2, text.length());
                            } else if (mod.op == DELETE) {
                                text = substring(text, 0, startLoc + index2)
                                    + substring(text, startLoc + xIndex(diffs, index1 + mod.text.length()), text.length());
                            }
                            if (mod.op != DELETE) {
                                index1 += mod.text.length();
                            }
                        }
                    }
                }
            }
        }
        text = substring(text, nullPadding.length(), text.length() - nullPadding.length());
        return new Object[] {text, results};
    }

    private static String addPadding(List<Patch> patches) {
        int paddingLength = PATCH_MARGIN;
        StringBuilder pad = new StringBuilder();
        for (int x = 1; x <= paddingLength; x++) {
            pad.append((char) x);
        }
        String nullPadding = pad.toString();
        for (Patch p : patches) {
            p.start1 += paddingLength;
            p.start2 += paddingLength;
        }
        Patch patch = patches.get(0);
        List<Diff> diffs = patch.diffs;
        if (diffs.isEmpty() || diffs.get(0).op != EQUAL) {
            diffs.add(0, new Diff(EQUAL, nullPadding));
            patch.start1 -= paddingLength;
            patch.start2 -= paddingLength;
            patch.length1 += paddingLength;
            patch.length2 += paddingLength;
        } else if (paddingLength > diffs.get(0).text.length()) {
            Diff first = diffs.get(0);
            int extraLength = paddingLength - first.text.length();
            first.text = nullPadding.substring(first.text.length()) + first.text;
            patch.start1 -= extraLength;
            patch.start2 -= extraLength;
            patch.length1 += extraLength;
            patch.length2 += extraLength;
        }
        patch = patches.get(patches.size() - 1);
        diffs = patch.diffs;
        if (diffs.isEmpty() || diffs.get(diffs.size() - 1).op != EQUAL) {
            diffs.add(new Diff(EQUAL, nullPadding));
            patch.length1 += paddingLength;
            patch.length2 += paddingLength;
        } else if (paddingLength > diffs.get(diffs.size() - 1).text.length()) {
            Diff last = diffs.get(diffs.size() - 1);
            int extraLength = paddingLength - last.text.length();
            last.text += nullPadding.substring(0, extraLength);
            patch.length1 += extraLength;
            patch.length2 += extraLength;
        }
        return nullPadding;
    }

    private static void splitMax(List<Patch> patches) {
        int patchSize = MATCH_MAX_BITS;
        for (int x = 0; x < patches.size(); x++) {
            if (patches.get(x).length1 <= patchSize) {
                continue;
            }
            Patch bigpatch = patches.remove(x--);
            int start1 = bigpatch.start1;
            int start2 = bigpatch.start2;
            String precontext = "";
            while (!bigpatch.diffs.isEmpty()) {
                Patch patch = new Patch();
                boolean empty = true;
                patch.start1 = start1 - precontext.length();
                patch.start2 = start2 - precontext.length();
                if (!precontext.isEmpty()) {
                    patch.length1 = precontext.length();
                    patch.length2 = precontext.length();
                    patch.diffs.add(new Diff(EQUAL, precontext));
                }
                while (!bigpatch.diffs.isEmpty() && patch.length1 < patchSize - PATCH_MARGIN) {
                    int diffType = bigpatch.diffs.get(0).op;
                    String diffText = bigpatch.diffs.get(0).text;
                    if (diffType == INSERT) {
                        patch.length2 += diffText.length();
                        start2 += diffText.length();
                        patch.diffs.add(bigpatch.diffs.remove(0));
                        empty = false;
                    } else if (diffType == DELETE && patch.diffs.size() == 1
                        && patch.diffs.get(0).op == EQUAL && diffText.length() > 2 * patchSize) {
                        patch.length1 += diffText.length();
                        start1 += diffText.length();
                        empty = false;
                        patch.diffs.add(new Diff(diffType, diffText));
                        bigpatch.diffs.remove(0);
                    } else {
                        diffText = substring(diffText, 0, patchSize - patch.length1 - PATCH_MARGIN);
                        patch.length1 += diffText.length();
                        start1 += diffText.length();
                        if (diffType == EQUAL) {
                            patch.length2 += diffText.length();
                            start2 += diffText.length();
                        } else {
                            empty = false;
                        }
                        patch.diffs.add(new Diff(diffType, diffText));
                        if (diffText.equals(bigpatch.diffs.get(0).text)) {
                            bigpatch.diffs.remove(0);
                        } else {
                            bigpatch.diffs.get(0).text = bigpatch.diffs.get(0).text.substring(diffText.length());
                        }
                    }
                }
                precontext = text2(patch.diffs);
                precontext = substring(precontext, precontext.length() - PATCH_MARGIN, precontext.length());
                String postcontext = substring(text1(bigpatch.diffs), 0, PATCH_MARGIN);
                if (!postcontext.isEmpty()) {
                    patch.length1 += postcontext.length();
                    patch.length2 += postcontext.length();
                    if (!patch.diffs.isEmpty() && patch.diffs.get(patch.diffs.size() - 1).op == EQUAL) {
                        patch.diffs.get(patch.diffs.size() - 1).text += postcontext;
                    } else {
                        patch.diffs.add(new Diff(EQUAL, postcontext));
                    }
                }
                if (!empty) {
                    patches.add(++x, patch);
                }
            }
        }
    }

    static String patchToText(List<Patch> patches) {
        StringBuilder b = new StringBuilder();
        for (Patch p : patches) {
            b.append(p);
        }
        return b.toString();
    }

    private static final Pattern PATCH_HEADER = Pattern.compile("@@ -(\\d+),?(\\d*) \\+(\\d+),?(\\d*) @@");

    static List<Patch> patchFromText(String textline) {
        List<Patch> patches = new ArrayList<>();
        if (textline.isEmpty()) {
            return patches;
        }
        String[] text = textline.split("\n", -1);
        int textPointer = 0;
        while (textPointer < text.length) {
            Matcher m = PATCH_HEADER.matcher(text[textPointer]);
            if (!m.matches()) {
                throw new IllegalArgumentException("Invalid patch string: " + text[textPointer]);
            }
            Patch patch = new Patch();
            patches.add(patch);
            patch.start1 = parseIndex(m.group(1));
            if (m.group(2).isEmpty()) {
                patch.start1--;
                patch.length1 = 1;
            } else if (m.group(2).equals("0")) {
                patch.length1 = 0;
            } else {
                patch.start1--;
                patch.length1 = parseIndex(m.group(2));
            }
            patch.start2 = parseIndex(m.group(3));
            if (m.group(4).isEmpty()) {
                patch.start2--;
                patch.length2 = 1;
            } else if (m.group(4).equals("0")) {
                patch.length2 = 0;
            } else {
                patch.start2--;
                patch.length2 = parseIndex(m.group(4));
            }
            textPointer++;
            while (textPointer < text.length) {
                String lineText = text[textPointer];
                char sign = lineText.isEmpty() ? 0 : lineText.charAt(0);
                String line;
                try {
                    line = decodeURI(lineText.isEmpty() ? "" : lineText.substring(1));
                } catch (UriException ex) {
                    throw new IllegalArgumentException("Illegal escape in patch_fromText: undefined");
                }
                if (sign == '-') {
                    patch.diffs.add(new Diff(DELETE, line));
                } else if (sign == '+') {
                    patch.diffs.add(new Diff(INSERT, line));
                } else if (sign == ' ') {
                    patch.diffs.add(new Diff(EQUAL, line));
                } else if (sign == '@') {
                    break;
                } else if (sign != 0) {
                    throw new IllegalArgumentException("Invalid patch mode \"" + sign + "\" in: " + line);
                }
                textPointer++;
            }
        }
        return patches;
    }

    private static int parseIndex(String digits) {
        String s = digits.replaceFirst("^0+(?=.)", "");
        if (s.length() > 9) {
            return Integer.MAX_VALUE / 4;
        }
        return Integer.parseInt(s);
    }

    // ------------------------------------------------------------ URIs

    private static final String URI_KEEP = "-_.!~*'();/?:@&=+$,#";
    private static final String URI_RESERVED = ";/?:@&=+$,#";
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    /** JavaScript's encodeURI. */
    static String encodeURI(String text) {
        StringBuilder b = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < 0x80 && ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                || URI_KEEP.indexOf(c) >= 0)) {
                b.append(c);
                continue;
            }
            int cp;
            if (Character.isLowSurrogate(c)) {
                throw new UriException();
            } else if (Character.isHighSurrogate(c)) {
                if (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) {
                    throw new UriException();
                }
                cp = Character.toCodePoint(c, text.charAt(++i));
            } else {
                cp = c;
            }
            for (byte x : new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8)) {
                b.append('%').append(HEX[(x >> 4) & 0xF]).append(HEX[x & 0xF]);
            }
        }
        return b.toString();
    }

    private static int hexVal(char c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        if (c >= 'A' && c <= 'F') {
            return c - 'A' + 10;
        }
        return -1;
    }

    private static int readByte(String text, int i) {
        if (i + 2 >= text.length()) {
            return -1;
        }
        if (text.charAt(i) != '%') {
            return -1;
        }
        int h = hexVal(text.charAt(i + 1));
        int l = hexVal(text.charAt(i + 2));
        if (h < 0 || l < 0) {
            return -1;
        }
        return h << 4 | l;
    }

    /** JavaScript's decodeURI: escapes of ;/?:@&amp;=+$,# stay as they are. */
    static String decodeURI(String text) {
        StringBuilder out = new StringBuilder(text.length());
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (c != '%') {
                out.append(c);
                i++;
                continue;
            }
            int b0 = readByte(text, i);
            if (b0 < 0) {
                throw new UriException();
            }
            if (b0 < 0x80) {
                if (URI_RESERVED.indexOf((char) b0) >= 0) {
                    out.append(text, i, i + 3);
                } else {
                    out.append((char) b0);
                }
                i += 3;
                continue;
            }
            int n;
            int cp;
            if ((b0 & 0xE0) == 0xC0) {
                n = 2;
                cp = b0 & 0x1F;
            } else if ((b0 & 0xF0) == 0xE0) {
                n = 3;
                cp = b0 & 0x0F;
            } else if ((b0 & 0xF8) == 0xF0) {
                n = 4;
                cp = b0 & 0x07;
            } else {
                throw new UriException();
            }
            for (int k = 1; k < n; k++) {
                int bk = readByte(text, i + 3 * k);
                if (bk < 0 || (bk & 0xC0) != 0x80) {
                    throw new UriException();
                }
                cp = cp << 6 | (bk & 0x3F);
            }
            int min = n == 2 ? 0x80 : n == 3 ? 0x800 : 0x10000;
            if (cp < min || cp > 0x10FFFF || (cp >= 0xD800 && cp <= 0xDFFF)) {
                throw new UriException();
            }
            out.appendCodePoint(cp);
            i += 3 * n;
        }
        return out.toString();
    }
}
