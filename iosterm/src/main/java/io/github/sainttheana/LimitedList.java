package io.github.sainttheana;

import java.util.Arrays;

/** Fixed size history with constant-time append and indexed reads. */
public class LimitedList<E> {
    private final Object[] data;
    private int head;
    private int size;

    public LimitedList(int maxSize) {
        if (maxSize < 0) throw new IllegalArgumentException("Negative capacity");
        data = new Object[maxSize];
    }

    // Preserve the legacy return value: true means the element was ignored.
    public boolean add(E value) {
        if (value == null || data.length == 0) return true;
        data[(head + size) % data.length] = value;
        if (size == data.length) head = (head + 1) % data.length;
        else size++;
        return false;
    }

    private int slot(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException("Index " + index);
        return (head + index) % data.length;
    }

    @SuppressWarnings("unchecked")
    public E get(int index) { return (E) data[slot(index)]; }

    public E set(int index, E value) {
        E old = get(index);
        data[slot(index)] = value;
        return old;
    }

    public E remove(int index) {
        E old = get(index);
        if (index == 0) {
            data[head] = null;
            head = (head + 1) % data.length;
        } else {
            for (int i = index; i + 1 < size; i++) data[slot(i)] = data[slot(i+1)];
            data[slot(size-1)] = null;
        }
        size--;
        return old;
    }

    public int size() { return size; }
    public void clear() { Arrays.fill(data, null); head = size = 0; }
}
