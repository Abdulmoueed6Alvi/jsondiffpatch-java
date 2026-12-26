# Changelog

## 0.1.2 (2026-12-26)

- JitPack build: run the installed Maven directly (JitPack's generated Maven
  wrapper could not download Maven). No code changes.

## 0.1.1 (2026-12-26)

- JitPack build settings (`jitpack.yml`, JDK 11) and JitPack install steps in
  the README. No code changes.

## 0.1.0 (2026-12-26)

- First version: diff, patch, unpatch and reverse with jsondiffpatch 0.7.7's
  delta format and options, text diffs through a built-in diff-match-patch
  port, JSON Patch (RFC 6902) output, and a JSON reader and writer that keep
  JavaScript's key order and number format.
