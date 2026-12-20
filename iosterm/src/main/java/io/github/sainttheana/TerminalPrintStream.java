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
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;

/** Uses PrintStream's normal formatting and never delegates back to System.out. */
public class TerminalPrintStream extends PrintStream {
    public TerminalPrintStream(FrameTerminalScreen screen) { super(new Sink(screen)); }

    private static final class Sink extends OutputStream {
        private final FrameTerminalScreen screen;
        private final CharsetDecoder decoder = Charset.defaultCharset().newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        private final ByteBuffer bytes = ByteBuffer.allocate(8192);
        private final CharBuffer chars = CharBuffer.allocate(8192);

        Sink(FrameTerminalScreen screen) { this.screen = screen; }

        @Override public void write(int b) throws IOException {
            bytes.put((byte) b);
            decode(false);
        }

        @Override public void write(byte[] b, int off, int len) throws IOException {
            if (off < 0 || len < 0 || off > b.length - len) throw new IndexOutOfBoundsException();
            while (len > 0) {
                int n = Math.min(len, bytes.remaining());
                bytes.put(b, off, n);
                off += n;
                len -= n;
                decode(false);
            }
        }

        private void decode(boolean end) throws IOException {
            bytes.flip();
            CoderResult result;
            do {
                result = decoder.decode(bytes, chars, end);
                if (result.isError()) result.throwException();
                emit();
            } while (result.isOverflow());
            bytes.compact(); // retain just the unfinished multibyte character
            if (!bytes.hasRemaining()) throw new IOException("Terminal decoder made no progress");
        }

        private void emit() {
            if (chars.position() == 0) return;
            chars.flip();
            screen.print(chars.toString());
            chars.clear();
        }

        @Override public void close() throws IOException {
            decode(true);
            while (decoder.flush(chars).isOverflow()) emit();
            emit();
        }
    }
}
