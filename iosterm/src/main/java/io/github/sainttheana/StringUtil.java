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

import com.googlecode.lanterna.TerminalTextUtils;

public class StringUtil {
    static int width(int cp) {
        if (cp == '\t') return 4;
        if (Character.isISOControl(cp)) return 0;
        return cp > Character.MAX_VALUE || TerminalTextUtils.isCharDoubleWidth((char) cp) ? 2 : 1;
    }

    // Always consume at least ESC. A partial CSI can be completed on a later print().
    static int escapeEnd(String s, int start) {
        int i = start + 1;
        if (i == s.length()) return i;
        char kind = s.charAt(i);
        if (kind == '[') {
            for (i++; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c >= '@' && c <= '~') return i + 1;
                if (c < ' ' || c > '?') break;
            }
        } else if (kind == ']') {
            for (i++; i < s.length(); i++) {
                if (s.charAt(i) == '\007') return i + 1;
                if (s.startsWith("\033\\", i)) return i + 2;
            }
        }
        return i;
    }

    public static int getDisplaySizeOfANSIString(String s) {
        int size = 0;
        for (int i = 0; i < s.length();) {
            int cp = s.codePointAt(i);
            if (cp == 27) i = escapeEnd(s, i);
            else {
                size += width(cp);
                i += Character.charCount(cp);
            }
        }
        return size;
    }
}
