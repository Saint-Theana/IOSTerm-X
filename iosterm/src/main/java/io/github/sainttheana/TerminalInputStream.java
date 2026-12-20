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

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;

/** FIFO input. A whole submitted command becomes visible atomically. */
public class TerminalInputStream extends InputStream {
    /** @deprecated Use wrap/read/clear so waiting readers are notified. */
    @Deprecated public volatile ArrayBlockingQueue<Byte> bytes = new ArrayBlockingQueue<>(2048);
    private boolean closed;
    private long consumed;
    // End byte positions of hidden commands. Only the priority handler may receive those.
    private final ArrayDeque<Long> hiddenEnds = new ArrayDeque<>();

    public void wrap(byte[] input) { submit(input, false); }

    synchronized void submit(byte[] input, boolean hidden) {
        Objects.requireNonNull(input, "input");
        if (closed) throw new IllegalStateException("Input stream closed");
        if (input.length == 0) return;
        if (input.length > bytes.remainingCapacity()) {
            int needed = Math.addExact(bytes.size(), input.length);
            int capacity = (int) Math.min(Integer.MAX_VALUE - 8L, Math.max(needed, 2L * bytes.size()));
            ArrayBlockingQueue<Byte> larger = new ArrayBlockingQueue<>(capacity);
            bytes.drainTo(larger);
            bytes = larger;
        }
        for (byte b : input) bytes.add(b);
        if (hidden) hiddenEnds.add(consumed + bytes.size());
        notifyAll();
    }

    @Override public synchronized int available() throws IOException { return bytes.size(); }

    private boolean awaitData() throws IOException {
        while (bytes.isEmpty() && !closed) {
            try { wait(); }
            catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("Interrupted while reading terminal input");
            }
        }
        return !bytes.isEmpty();
    }

    private int nextByte() {
        int value = bytes.remove() & 0xff;
        consumed++;
        while (!hiddenEnds.isEmpty() && hiddenEnds.peek() <= consumed) hiddenEnds.remove();
        return value;
    }

    @Override public synchronized int read() throws IOException {
        return awaitData() ? nextByte() : -1;
    }

    @Override public int read(byte[] b) throws IOException { return read(b, 0, b.length); }

    @Override public synchronized int read(byte[] b, int off, int len) throws IOException {
        if (off < 0 || len < 0 || off > b.length - len) throw new IndexOutOfBoundsException();
        if (len == 0) return 0;
        if (!awaitData()) return -1;
        int count = Math.min(bytes.size(), len);
        for (int i=0; i<count; i++) b[off+i] = (byte) nextByte();
        return count;
    }

    synchronized Line readCommand() throws IOException {
        java.io.ByteArrayOutputStream line = new java.io.ByteArrayOutputStream();
        boolean hidden = false;
        while (awaitData()) {
            hidden |= !hiddenEnds.isEmpty() && hiddenEnds.peek() == consumed + 1;
            int b = nextByte();
            if (b == '\n') return new Line(line.toString(), hidden);
            if (b != '\r') line.write(b);
        }
        return line.size() == 0 ? null : new Line(line.toString(), hidden);
    }

    static final class Line {
        final String text;
        final boolean hidden;
        Line(String text, boolean hidden) { this.text = text; this.hidden = hidden; }
    }

    public synchronized void clear() {
        bytes.clear();
        hiddenEnds.clear();
        consumed = 0;
    }

    @Override public synchronized void close() {
        closed = true;
        notifyAll();
    }
}
