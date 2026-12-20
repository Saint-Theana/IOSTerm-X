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

import java.util.ArrayList;
import java.util.List;

/** Wrap a logical line by terminal cells. Only SGR styling can reach the renderer. */
public class StringContentParser {
    private final String text;
    private final int width;

    public StringContentParser(String text, int lineSize) {
        this.text = text;
        this.width = Math.max(1, lineSize);
    }

    public List<String> parse() {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        StringBuilder style = new StringBuilder();
        int used = 0;
        for (int i = 0; i < text.length();) {
            int cp = text.codePointAt(i);
            if (cp == 27) {
                int end = StringUtil.escapeEnd(text, i);
                if (end - i <= 96 && text.startsWith("\033[", i) && text.charAt(end-1) == 'm') {
                    String sgr = text.substring(i, end);
                    if (sgr.equals("\033[m")) sgr = "\033[0m";
                    if (sgr.equals("\033[0m")) style.setLength(0);
                    else if (style.length() + sgr.length() <= 256) style.append(sgr);
                    line.append(sgr);
                }
                i = end;
                continue;
            }
            i += Character.charCount(cp);
            if (cp == '\n') {
                lines.add(line.toString());
                line.setLength(0);
                line.append(style);
                used = 0;
                continue;
            }
            int count = cp == '\t' ? 4 : 1;
            if (cp == '\t') cp = ' ';
            int cells = StringUtil.width(cp);
            if (cells == 0) continue;
            if (cells > width) { cp = '?'; cells = 1; }
            for (int j = 0; j < count; j++) {
                if (used + cells > width) {
                    lines.add(line.toString());
                    line.setLength(0);
                    line.append(style);
                    used = 0;
                }
                line.appendCodePoint(cp);
                used += cells;
            }
        }
        lines.add(line.toString());
        return lines;
    }
}
