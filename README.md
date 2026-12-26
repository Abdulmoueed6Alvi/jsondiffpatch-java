# jsondiffpatch for Java

Diff and patch JSON on the JVM, with the same deltas as the JavaScript library
[jsondiffpatch](https://github.com/benjamine/jsondiffpatch).

A delta made in Java can be applied, reversed or shown (with jsondiffpatch's
HTML or console formatters) in a browser or Node, and a delta made in
JavaScript can be applied in Java. The delta JSON is byte for byte the same as
jsondiffpatch's, key order included.

- Same delta format as jsondiffpatch 0.7.7: objects, arrays with LCS, moves,
  object hashes, text diffs for long strings
- Text diffs come from a built-in port of diff-match-patch, so the patch text
  matches `jsondiffpatch/with-text-diffs` exactly
- JSON Patch (RFC 6902) output, like jsondiffpatch's `jsonpatch` formatter
- Works on plain `Map` and `List` values, so it fits Jackson, Gson or any
  other JSON library, and has its own small JSON reader and writer
- No dependencies, Java 11 or newer

## Install

From [JitPack](https://jitpack.io/#Abdulmoueed6Alvi/jsondiffpatch-java) (no account needed). Maven:

```xml
<repositories>
  <repository>
    <id>jitpack.io</id>
    <url>https://jitpack.io</url>
  </repository>
</repositories>

<dependency>
  <groupId>com.github.Abdulmoueed6Alvi</groupId>
  <artifactId>jsondiffpatch-java</artifactId>
  <version>v0.1.1</version>
</dependency>
```

Gradle: add `maven { url = uri("https://jitpack.io") }` to `repositories`, then
`implementation("com.github.Abdulmoueed6Alvi:jsondiffpatch-java:v0.1.1")`.

Maven Central (`io.github.abdulmoueed6alvi:jsondiffpatch`) is planned.

## Use

```java
JsonDiffPatch dp = new JsonDiffPatch();
Object left = Json.parse("{\"name\":\"Ada\",\"langs\":[\"en\",\"fr\"],\"born\":1815}");
Object right = Json.parse("{\"name\":\"Ada Lovelace\",\"langs\":[\"en\",\"fr\",\"it\"],\"born\":1815}");

Object delta = dp.diff(left, right);
System.out.println(Json.stringify(delta));

Object patched = dp.patch(JsonDiffPatch.deepClone(left), delta); // equal to right
Object original = dp.unpatch(patched, delta);                    // equal to left
System.out.println(Json.stringify(original));
System.out.println(Json.stringify(dp.reverse(delta)));
```

```text
{"name":["Ada","Ada Lovelace"],"langs":{"2":["it"],"_t":"a"}}
{"name":"Ada","langs":["en","fr"],"born":1815}
{"name":["Ada Lovelace","Ada"],"langs":{"_t":"a","_2":["it",0,0]}}
```

`patch` and `unpatch` change maps and lists in place, as jsondiffpatch does
(immutable ones, like `Map.of`, are copied). Use the returned value, and pass
`JsonDiffPatch.deepClone(value)` when you want to keep the original.

A delta is `null` when nothing changed, a `List` for a change to one value, or
a `Map` for changes inside an object or array. To apply a delta that came from
JavaScript, parse its JSON and pass it to `patch`.

### Values

Values are what any JSON library gives: `null`, `Boolean`, any `Number`,
`String`, `List` and `Map` with string keys. Numbers are compared by value, as
JavaScript compares them, so `1` and `1.0` are equal. `java.util.Date` and
`java.time.Instant` are compared and written as dates.

`Json.parse` reads objects into `LinkedHashMap`s, which keep the key order
the way `JSON.parse` does, so the delta comes out in the same order as in
JavaScript. `Json.stringify` writes any of these values as `JSON.stringify`
would, numbers included (`1e+21`, `0.000001`); `Json.stringify(value, 2)`
indents.

### Options

```java
JsonDiffPatch dp = JsonDiffPatch.builder()
    // Match array items by id instead of by value, so edits and moves show up.
    .objectHash((item, index) -> item instanceof Map ? ((Map<?, ?>) item).get("id") : null)
    // Store long strings (60 characters or more) as small text diffs.
    .textDiff(true)
    // Leave some properties out of the diff.
    .propertyFilter((name, context) -> !name.equals("updatedAt"))
    .build();

Object left = Json.parse("{\"todos\":[{\"id\":1,\"done\":false},{\"id\":2,\"done\":false}],"
    + "\"notes\":\"Buy milk, bread and eggs on the way home, and call the plumber about the sink.\","
    + "\"updatedAt\":\"2026-12-21\"}");
Object right = Json.parse("{\"todos\":[{\"id\":2,\"done\":true},{\"id\":1,\"done\":false}],"
    + "\"notes\":\"Buy milk, bread and cheese on the way home, and call the plumber about the sink.\","
    + "\"updatedAt\":\"2026-12-22\"}");
System.out.println(Json.stringify(dp.diff(left, right)));
```

```text
{"todos":{"0":{"done":[false,true]},"_t":"a","_1":["",0,3]},"notes":["@@ -17,12 +17,14 @@\n and \n-eggs\n+cheese\n  on \n",0,2]}
```

Every jsondiffpatch option is there: `objectHash`, `matchByPosition`,
`detectMove`, `includeValueOnMove`, `textDiff`, `textDiffMinLength`,
`propertyFilter`, `cloneDiffValues`, `cloneFunction` and `omitRemovedValues`.
`new JsonDiffPatch()` has jsondiffpatch's defaults. A `JsonDiffPatch` holds no
state between calls, so one instance can be shared between threads.

### JSON Patch

```java
JsonDiffPatch dp = new JsonDiffPatch();
Object delta = dp.diff(
    Json.parse("{\"name\":\"Ada\",\"langs\":[\"en\",\"fr\"]}"),
    Json.parse("{\"name\":\"Ada Lovelace\",\"langs\":[\"fr\",\"en\",\"it\"]}"));
for (JsonPatchOperation op : JsonDiffPatch.toJsonPatch(delta)) {
    System.out.println(op);
}
```

```text
{"op":"replace","path":"/name","value":"Ada Lovelace"}
{"op":"move","from":"/langs/1","path":"/langs/0"}
{"op":"add","path":"/langs/2","value":"it"}
```

The operations are the ones jsondiffpatch's `jsonpatch` formatter gives, in the
same order. `op.toMap()` gives each one as a map for another JSON library. JSON
Patch has no text diffs, so use a patcher without `textDiff` for this.

There is a fuller example in [examples/AuditLog.java](examples/AuditLog.java):
an audit log that stores the delta of every change and can undo any of them.

```sh
mvn -q compile && java -cp target/classes examples/AuditLog.java
```

## How it is tested against jsondiffpatch

The tests in `CompatTest` run jsondiffpatch 0.7.7 in Node next to the Java
code and compare the results:

- Random pairs of documents (nested objects, arrays with moves, object hashes,
  filters, text, numbers, Unicode) under 12 sets of options. Diff, patch,
  unpatch and reverse give the same results, and the delta JSON is the same
  byte for byte. Before the first release this ran for 100 seeds: 36,000
  documents.
- Every Java delta is also applied by jsondiffpatch in JavaScript.
- Random text edits, emoji included, give the same text diff patch strings as
  `jsondiffpatch/with-text-diffs` (24,000 in the 100-seed run), and patching
  fuzzy (changed) text gives the same result.

The comparison tests need Node 18 or newer:

```sh
cd src/test/js && npm ci && cd ../../..
mvn test
# more random documents
JSONDIFFPATCH_SEEDS=1-50 mvn test
```

Without Node the comparison tests are skipped and the rest still run.

Two differences on purpose:

- jsondiffpatch 0.7.7 can get `reverse` wrong for some array deltas with moves
  (the reversed delta does not undo the change). This version gives a reversed
  delta that does undo it. The tests check for this case and accept it.
- For a long string with a lone UTF-16 surrogate, jsondiffpatch's text diff
  throws (JavaScript's `encodeURI` can't write it); this version stores the
  change as `[old, new]` instead.

## Speed

On the machine the tests ran on, a small object diff takes about 2 µs and a
text diff of a 1 KB string with one edit about 10 µs.

## Releasing to Maven Central

`mvn -Prelease deploy` builds the sources and javadoc jars, signs them with
GPG and uploads them through the Central Publisher Portal. It needs the
`io.github.abdulmoueed6alvi` namespace verified on central.sonatype.com, a
user token in `~/.m2/settings.xml` (server id `central`) and a GPG key.

## License

MIT. jsondiffpatch is MIT, by Benjamin Eidelman. The diff-match-patch port in
`DiffMatchPatch.java` is Apache 2.0, from Google's diff-match-patch and the
@dmsnell/diff-match-patch fork that jsondiffpatch uses. See [LICENSE](LICENSE),
[LICENSE-APACHE-2.0](LICENSE-APACHE-2.0) and [NOTICE](NOTICE).
