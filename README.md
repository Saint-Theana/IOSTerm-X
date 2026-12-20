# IOSTerm-X
[![](https://jitpack.io/v/Saint-Theana/IOSTerm-X.svg)](https://jitpack.io/#Saint-Theana/IOSTerm-X)
![gif](https://raw.githubusercontent.com/Saint-Theana/IOSTerm-X/master/xxx.gif)

A terminal for editing commands while background output continues, built on [Lanterna](https://github.com/mabe02/lanterna).

## Build and run

Use JDK 8 or 17 with the included Gradle wrapper. On Windows use `gradlew.bat` in place of `sh gradlew`.

```sh
sh gradlew :iosterm:build :app:jar
java -jar app/build/libs/output-0.1.0.jar
```

Try `help`, `burst` (10,000 lines), `mask` (wait for the prompt, then enter dummy text) and `exit`.
The demo saves visible commands in `.iosterm-demo.history`. For a Linux PTY smoke test run
`python3 tests/linux-pty.py` after building.

## Library

Use the local `:iosterm` project or its JAR and Lanterna 3.1.5 for this revision.
Published JitPack versions refer to upstream releases.

```java
try (BasicTerminal terminal = new BasicTerminal()) {
    terminal.setOverrideStandardIn(true);
    terminal.setOverrideStandardOut(true);
    terminal.setOverrideStandardErr(true);
    terminal.process();
    java.util.Scanner scanner = new java.util.Scanner(System.in);
    while (scanner.hasNextLine()) {
        String line = scanner.nextLine();
        if ("exit".equals(line)) break;
        terminal.out.println("Received " + line.length() + " characters");
    }
}
```

- Standard stream overrides are off by default. Use `terminal.getInputStream()` before accepting input to read directly, or set the overrides before calling `process()`.
- Use one consumer per stream. For priority callbacks, register handlers and start `new InputDistributor(terminal.getInputStream()).start()`. The registry is shared across instances. Unregister handlers when finished.
- Use `disableInputVisibility()` before requesting private input and `enableInputVisibility()` after reading it. The application still receives the line. The terminal omits it from history and skips permanent observers when using its own input stream.
- `new BasicTerminal()` saves the last 100 visible nonblank commands in `.history`. Use `new BasicTerminal((java.io.File) null)` to disable persistence.
- In browse mode (Ctrl+B), use arrows and Page Up/Down. Ctrl+F freezes output. Esc leaves the active mode. Outside browse mode the arrows recall commands and restore the current draft.
- Output is asynchronous. `FrameTerminalScreen.awaitRefresh(timeoutMillis)` lets tests wait for a particular update. Use `getLastFailure()` to inspect errors and `close()` or `destroy()` when done.

## License
```
Copyright (C) 2023  Saint-Theana

This library is free software; you can redistribute it and/or
modify it under the terms of the GNU Lesser General Public
License as published by the Free Software Foundation; either
version 2.1 of the License, or (at your option) any later version.

This library is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
Lesser General Public License for more details.

You should have received a copy of the GNU Lesser General Public
License along with this library; if not, write to the Free Software
Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301
USA

Please contact Saint-Theana by email the.winter.will.come@gmail.com if you need
additional information or have any questions
```
