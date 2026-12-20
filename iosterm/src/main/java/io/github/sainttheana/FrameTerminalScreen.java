/*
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
 */
package io.github.sainttheana;

import com.googlecode.lanterna.TerminalPosition;
import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.TerminalTextUtils;
import com.googlecode.lanterna.TextCharacter;
import com.googlecode.lanterna.graphics.StyleSet;
import com.googlecode.lanterna.screen.TerminalScreen;
import com.googlecode.lanterna.terminal.Terminal;
import com.googlecode.lanterna.terminal.TerminalResizeListener;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

/** Producers update the model. Only the renderer performs terminal refreshes. */
public class FrameTerminalScreen extends TerminalScreen
        implements Runnable, ThreadFactory, TerminalResizeListener {
    private static final long FRAME_NS = TimeUnit.MILLISECONDS.toNanos(16);
    private final Object model = new Object();
    private final Text history = new Text(2000);
    private final StringBuilder partial = new StringBuilder();
    private final StringBuilder input = new StringBuilder();
    private String prompt = "root@computer \033[32m~\033[0m# ";
    private int caret;
    private boolean visible = true;
    private boolean browsing, frozen;
    private List<String> pinned;
    private int offset;
    private long logRevision;

    private final Object lifecycle = new Object();
    private final Object progress = new Object();
    private final AtomicReference<TerminalSize> pending = new AtomicReference<>();
    private final AtomicBoolean dirty = new AtomicBoolean();
    private final AtomicLong revision = new AtomicLong();
    private final AtomicBoolean complete = new AtomicBoolean();
    private volatile TerminalSize size;
    private volatile Thread renderer;
    private volatile boolean running;
    private volatile long displayed;
    private volatile long stopTarget;
    private volatile boolean drainInput;
    private volatile IOException failure;
    // Renderer-owned cache. Input edits don't reparse the output history.
    private long renderedLog = -1;
    private String[] previous = new String[0];

    public FrameTerminalScreen(Terminal terminal) throws IOException {
        super(terminal);
        size = getTerminalSize();
    }

    @Override public Thread newThread(Runnable task) {
        Thread t = new Thread(task, "IOSTerm-Render");
        t.setDaemon(true);
        return t;
    }

    private void changed() {
        revision.incrementAndGet();
        if (dirty.compareAndSet(false, true)) LockSupport.unpark(renderer);
    }

    // Lanterna can call these methods with the terminal monitor held. Never take
    // the screen/model monitor, enqueue into a blocking queue, or draw here.
    @Override protected void addResizeRequest(TerminalSize next) { onResize(next); }
    @Override public void onResized(Terminal terminal, TerminalSize next) { onResize(next); }
    public void onResize(TerminalSize next) {
        if (next == null) return;
        pending.set(next);
        changed();
    }

    public void initSize() { onResize(getTerminalSize()); }
    public int getColumn() { return size.getColumns(); }
    public IOException getLastFailure() { return failure; }

    @Override public void startScreen() throws IOException {
        synchronized (lifecycle) {
            if (running) return;
            if (renderer != null && renderer.isAlive()) throw new IOException("Screen still stopping");
            try {
                super.startScreen();
                failure = null;
                stopTarget = 0;
                drainInput = false;
                complete.set(true);
                running = true;
                renderer = newThread(this);
                changed();
                renderer.start();
            } catch (IOException | RuntimeException ex) {
                running = false;
                try { super.stopScreen(false); } catch (IOException suppressed) { ex.addSuppressed(suppressed); }
                throw ex;
            }
        }
    }

    @Override public void stopScreen() throws IOException { stopScreen(false); }
    @Override public void stopScreen(boolean flushInput) throws IOException {
        Thread worker;
        synchronized (lifecycle) {
            if (running) {
                stopTarget = revision.get();
                drainInput = flushInput;
                running = false;
            }
            worker = renderer;
            LockSupport.unpark(worker);
        }
        if (worker == null || worker == Thread.currentThread()) return;
        try { worker.join(2000); }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted stopping terminal renderer");
        }
        if (worker.isAlive()) throw new IOException("Terminal renderer did not stop in 2 seconds");
        if (failure != null) throw failure;
    }

    /** Wait for the changes already submitted, never for future log traffic. */
    public boolean awaitRefresh(long timeoutMillis) throws InterruptedException {
        long target = revision.get();
        long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis);
        synchronized (progress) {
            while (displayed < target && running) {
                long left = end - System.nanoTime();
                if (left <= 0) return false;
                TimeUnit.NANOSECONDS.timedWait(progress, left);
            }
            return displayed >= target;
        }
    }

    @Override public void run() {
        if (Thread.currentThread() != renderer) return;
        long nextFrame = System.nanoTime();
        try {
            while (running || displayed < stopTarget) {
                if (running && !dirty.get()) {
                    LockSupport.park(this);
                } else {
                    long remaining = nextFrame - System.nanoTime();
                    if (running && remaining > 0) {
                        LockSupport.parkNanos(this, remaining);
                    } else {
                        dirty.set(false);
                        long target = revision.get();
                        nextFrame = System.nanoTime() + FRAME_NS;
                        refreshFrame(complete.getAndSet(false) ? RefreshType.COMPLETE : RefreshType.AUTOMATIC);
                        displayed = target;
                        synchronized (progress) { progress.notifyAll(); }
                    }
                }
                if (Thread.interrupted()) break;
            }
        } catch (UncheckedIOException ex) {
            failure = ex.getCause();
        } catch (RuntimeException ex) {
            failure = new IOException("Terminal render failed", ex);
        } finally {
            running = false;
            synchronized (progress) { progress.notifyAll(); }
            try { super.stopScreen(drainInput); }
            catch (IOException ex) {
                if (failure == null) failure = ex;
                else failure.addSuppressed(ex);
            }
        }
    }

    public void refreshFrame(RefreshType type) {
        if (Thread.currentThread() != renderer) {
            if (type == RefreshType.COMPLETE) complete.set(true);
            changed();
            return;
        }
        try { draw(type); }
        catch (IOException ex) { throw new UncheckedIOException(ex); }
    }

    public void setMaxContentSize(int limit) {
        synchronized (model) {
            history.setMaxContentSize(limit);
            logRevision++;
        }
        changed();
    }

    public void print(String text) { write(String.valueOf(text), false); }
    public void println(String text) { write(String.valueOf(text), true); }

    private void write(String text, boolean newline) {
        synchronized (model) {
            int start = 0;
            for (int end; (end = text.indexOf('\n', start)) >= 0; start = end + 1) {
                partial.append(text, start, end);
                finishLine();
            }
            partial.append(text, start, text.length());
            if (newline) finishLine();
            if (pinned != null) return;
            logRevision++;
        }
        changed();
    }

    private void finishLine() {
        int end = partial.length();
        if (end > 0 && partial.charAt(end - 1) == '\r') partial.setLength(end - 1);
        history.appendLine(partial.toString());
        partial.setLength(0);
    }

    private List<String> snapshot(int count) {
        List<String> result = history.getLastLines(count);
        if (partial.length() > 0) result.add(partial.toString());
        return result;
    }

    public boolean isBrowsing() { synchronized (model) { return browsing; } }
    public boolean isFrozen() { synchronized (model) { return frozen; } }

    public void browse() {
        synchronized (model) {
            browsing = !browsing;
            if (!browsing && !frozen) followTail();
        }
        changed();
    }

    public void freeze() {
        synchronized (model) {
            frozen = !frozen;
            if (frozen && pinned == null) pinned = snapshot(history.getSize());
            if (!frozen && (!browsing || offset == 0)) followTail();
            logRevision++;
        }
        changed();
    }

    private void followTail() {
        pinned = null;
        offset = 0;
        logRevision++;
    }

    public void pageUp(int pages) { scrollLines(-pages * Math.max(1, size.getRows() - 1)); }
    public void pageDown(int pages) { scrollLines(pages * Math.max(1, size.getRows() - 1)); }

    public boolean scrollLines(int delta) {
        synchronized (model) {
            if (!browsing || frozen || delta == 0 || (offset == 0 && delta > 0)) return false;
            if (pinned == null) {
                if (history.getSize() == 0 && partial.length() == 0) return false;
                pinned = snapshot(history.getSize());
            }
            offset = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, (long) offset - delta));
            if (offset == 0) followTail();
            else logRevision++;
        }
        changed();
        return true;
    }

    public void refreshBuffer() {
        synchronized (model) { logRevision++; }
        changed();
    }

    public void disableInputVisibility() { synchronized (model) { visible = false; } changed(); }
    public void enableInputVisibility() { synchronized (model) { visible = true; } changed(); }
    public void updateInput() { changed(); }
    public void updateInput(String value) { wrap(value); }
    public String getCusorText() { synchronized (model) { return prompt; } }
    public void setCursorText(String value) {
        synchronized (model) { prompt = value == null ? "" : value; }
        changed();
    }

    public String getInput() { synchronized (model) { return input.toString(); } }
    public void wrap(String text) {
        synchronized (model) {
            input.setLength(0);
            if (text != null) input.append(text);
            caret = input.length();
        }
        changed();
    }
    @Override public void clear() { wrap(""); }
    public void append(Character ch) {
        if (ch == null || Character.isISOControl(ch)) return;
        synchronized (model) { input.insert(caret++, ch.charValue()); }
        changed();
    }
    public void delete() {
        synchronized (model) {
            if (caret == 0) return;
            int left = input.offsetByCodePoints(caret, -1);
            input.delete(left, caret);
            caret = left;
        }
        changed();
    }
    public void deleteForward() {
        synchronized (model) {
            if (caret == input.length()) return;
            input.delete(caret, input.offsetByCodePoints(caret, 1));
        }
        changed();
    }
    public void goLeft() {
        synchronized (model) { if (caret > 0) caret = input.offsetByCodePoints(caret, -1); }
        changed();
    }
    public void goRight() {
        synchronized (model) { if (caret < input.length()) caret = input.offsetByCodePoints(caret, 1); }
        changed();
    }
    public void goToStart() { synchronized (model) { caret = 0; } changed(); }
    public void gotoEnd() { synchronized (model) { caret = input.length(); } changed(); }

    private void draw(RefreshType type) throws IOException {
        TerminalSize next = pending.getAndSet(null);
        if (next != null && !next.equals(size)) {
            super.addResizeRequest(next);
            super.doResizeIfNecessary();
            size = getTerminalSize();
            type = RefreshType.COMPLETE;
        }
        int cols = size.getColumns(), rows = size.getRows();
        if (cols < 1 || rows < 1) return;
        if (type == RefreshType.COMPLETE || previous.length != rows) {
            super.clear();
            previous = new String[rows];
            renderedLog = -1;
        }

        // Take only a short snapshot under the model lock. Reflow and I/O can
        // take arbitrarily long without blocking writers or the key handler.
        final int inputRow = rows - 1;
        List<String> lines = null;
        long version;
        int skip, cursor;
        String prefix, command;
        boolean mask;
        synchronized (model) {
            version = logRevision;
            skip = offset;
            if (version != renderedLog) lines = pinned == null ? snapshot(inputRow) : pinned;
            prefix = (frozen ? "[FROZEN Esc] " : browsing ? "[BROWSE Esc] " : "") + prompt;
            command = input.toString();
            cursor = caret;
            mask = !visible;
        }
        if (lines != null) {
            paintLog(lines, inputRow, cols, skip, version);
            renderedLog = version;
        }
        paintInput(prefix, command, cursor, mask, inputRow, cols);
        super.refresh(type);
    }

    private void paintLog(List<String> lines, int rows, int cols, int skip, long version) {
        List<String> bottomFirst = new ArrayList<>();
        for (int i = lines.size() - 1; i >= 0 && bottomFirst.size() < (long) rows + skip; i--) {
            List<String> wrapped = new StringContentParser(lines.get(i), cols).parse();
            for (int j = wrapped.size() - 1; j >= 0; j--) bottomFirst.add(wrapped.get(j));
        }
        int actual = Math.min(skip, Math.max(0, bottomFirst.size() - rows));
        if (actual != skip) {
            synchronized (model) {
                if (logRevision == version) {
                    offset = actual;
                    if (actual == 0 && !frozen) {
                        followTail();
                        changed();
                    }
                }
            }
        }
        int count = Math.min(rows, bottomFirst.size() - actual);
        for (int row = 0; row < rows; row++) {
            paintRow(row, row < count ? bottomFirst.get(actual + count - row - 1) : "");
        }
    }

    private void paintInput(String prefix, String text, int cursor, boolean mask, int row, int cols) {
        int room = cols - 1;
        if (!text.isEmpty() && StringUtil.getDisplaySizeOfANSIString(prefix) >= room) room /= 2;
        String promptLine = room == 0 ? "" : new StringContentParser(prefix, room).parse().get(0);
        int prefixCells = StringUtil.getDisplaySizeOfANSIString(promptLine);
        int left = cursor, used = 0;
        while (left > 0) {
            int cp = text.codePointBefore(left);
            int w = mask ? 1 : StringUtil.width(cp);
            if (prefixCells + used + w >= cols) break;
            used += w;
            left -= Character.charCount(cp);
        }
        int column = prefixCells + used;
        StringBuilder display = new StringBuilder(promptLine).append("\033[0m");
        int cells = prefixCells;
        for (int i = left; i < text.length();) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (mask) cp = '*';
            if (Character.isISOControl(cp)) continue;
            cells += StringUtil.width(cp);
            if (cells > cols) break;
            display.appendCodePoint(cp);
        }
        paintRow(row, display.toString());
        setCursorPosition(new TerminalPosition(column, row));
    }

    private void paintRow(int row, String line) {
        if (line.equals(previous[row])) return;
        if (previous[row] != null) {
            for (int col = 0; col < size.getColumns(); col++) setCharacter(col, row, TextCharacter.DEFAULT_CHARACTER);
        }
        putCSIStyledString(0, row, line);
        previous[row] = line;
    }

    public void putCSIStyledString(int column, int row, String text) {
        StyleSet.Set base = new StyleSet.Set(newTextGraphics());
        StyleSet.Set style = new StyleSet.Set(base);
        for (int i = 0; i < text.length() && column < size.getColumns();) {
            if (text.charAt(i) == 27) {
                int end = StringUtil.escapeEnd(text, i);
                if (end - i <= 96 && text.startsWith("\033[", i) && text.charAt(end-1) == 'm') {
                    try { TerminalTextUtils.updateModifiersFromCSICode(text.substring(i, end), style, base); }
                    catch (IllegalArgumentException ignored) { style.setStyleFrom(base); }
                }
                i = end;
            } else {
                int end = text.indexOf(27, i);
                if (end == -1) end = text.length();
                TextCharacter[] chars = TextCharacter.fromString(text.substring(i, end),
                        style.getForegroundColor(), style.getBackgroundColor(), style.getActiveModifiers());
                for (TextCharacter cell : chars) {
                    int w = cell.isDoubleWidth() ? 2 : 1;
                    if (column + w > size.getColumns()) return;
                    setCharacter(column, row, cell);
                    column += w;
                }
                i = end;
            }
        }
    }
}
