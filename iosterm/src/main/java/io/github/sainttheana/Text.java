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

/** A bounded history of complete logical lines, independent of screen width. */
public class Text {
    private int currentIndex;
    private LimitedList<String> contents;

    public Text(int maxContentSize) { contents = new LimitedList<>(maxContentSize); }

    public void setMaxContentSize(int size) {
        LimitedList<String> next = new LimitedList<>(size);
        for (int i = Math.max(0, contents.size() - size); i < contents.size(); i++) next.add(contents.get(i));
        contents = next;
        setCurrentIndex(currentIndex);
    }

    public void setCurrentIndex(int index) {
        currentIndex = Math.max(0, Math.min(index, contents.size() - 1));
    }

    public int getCurrentIndex() { return currentIndex; }
    public int getSize() { return contents.size(); }
    public String getLastLine() { return getSize() == 0 ? "" : contents.get(getSize() - 1); }
    public void appendLine(String line) { contents.add(line); }
    public void setLast(String line) {
        if (contents.size() == 0) contents.add(line);
        else contents.set(contents.size() - 1, line);
    }

    public List<String> getLastLines(int count) {
        int n = Math.max(0, Math.min(count, getSize()));
        return getLines(getSize() - n, n);
    }

    public List<String> getLines(int start, int count) {
        setCurrentIndex(start);
        int n = Math.max(0, Math.min(count, getSize() - currentIndex));
        List<String> result = new ArrayList<>(n);
        for (int i = 0; i < n; i++) result.add(contents.get(currentIndex + i));
        return result;
    }
}
