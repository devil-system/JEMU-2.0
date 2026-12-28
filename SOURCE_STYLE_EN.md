# Java source style

JEMU's Java sources in `src/jemu/` and its Java development tools use a common
file banner and four-space indentation. Each banner has a short English
`Purpose` description, the JEMU 2.0 project details, company and maintainer credits.
Descriptions are maintained in `tools/java_file_descriptions.json`.

Original author, copyright and license notices remain in their files. The project
banner identifies the JEMU project; it does not replace those original notices.
Third-party library sources in `src/com/`, `src/javazoom/` and `src/org/` retain
their original formatting and headers.

## Layout

- UTF-8, LF line endings and a final newline.
- Four spaces, with opening braces on the declaration/control-statement line.
- Expanded method bodies and consistent layout for control flow.
- Consistent spacing around operators, parameters and declarations.
- A target line length of 100 characters; long literals and notices can exceed it.
- Import order and import membership are preserved.
- Standard Java modifier order, such as `public static final`.

`.editorconfig` records the common editor settings. The reproducible formatter
uses the four-space AOSP mode of **google-java-format 1.7**, which runs on Java 8.
The formatter is an external development tool, not a runtime dependency.

Download its [all-deps JAR from Maven Central](https://repo.maven.apache.org/maven2/com/google/googlejavaformat/google-java-format/1.7/google-java-format-1.7-all-deps.jar).
Then, from this directory:

```text
python tools/format_java_sources.py --formatter /path/to/google-java-format-1.7-all-deps.jar
python tools/format_java_sources.py --formatter /path/to/google-java-format-1.7-all-deps.jar --check
```

Use `--jdk /path/to/jdk` to choose a JDK explicitly. Add a description to the JSON
catalog when adding a project Java file; removed files should be removed there too.
The wrapper preserves the aligned file banner, retains redundant declaration
semicolons and verifies the Java token stream, allowing only modifier reordering.
It does not refactor implementations or remove imports.

For the initial cleanup, all emulator Java sources were compiled before and after
formatting with Java 8 and `-g:none`. The resulting class files were compared to
verify unchanged executable bytecode independently of line numbers and comments.
