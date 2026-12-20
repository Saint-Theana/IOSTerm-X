package io.github.sainttheana;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

/** Register through the methods below. Callback code never runs while the registry is locked. */
public class InputDistributor extends Thread {
    @Deprecated public static LinkedList<InputReader> readers = new LinkedList<>();
    @Deprecated public static List<InputReader> permanentReaders = new ArrayList<>();

    private InputStream source;
    public InputDistributor() { super("IOSTerm-Distributor"); }
    public InputDistributor(InputStream source) { this(); this.source = source; }

    @Override public synchronized void start() {
        if (source == null) source = System.in;
        super.start();
    }

    public static synchronized void registerHighPriority(InputReader reader) {
        if (!readers.contains(reader)) readers.addFirst(reader);
    }
    public static synchronized void registerLowPriority(InputReader reader) {
        if (!readers.contains(reader)) readers.addLast(reader);
    }
    public static synchronized void registerAlways(InputReader reader) {
        if (!permanentReaders.contains(reader)) permanentReaders.add(reader);
    }
    public static synchronized void unregister(InputReader reader) {
        readers.remove(reader);
        permanentReaders.remove(reader);
    }

    public interface InputReader { void read(String string); }

    private static void deliver(InputReader reader, String line) {
        try { reader.read(line); }
        catch (RuntimeException ex) {
            System.err.println("Input handler failed: " + ex.getClass().getName());
        }
    }

    private static void dispatch(String line, boolean hidden) {
        InputReader[] listeners;
        InputReader first;
        synchronized (InputDistributor.class) {
            listeners = hidden ? new InputReader[0] : permanentReaders.toArray(new InputReader[0]);
            first = readers.peekFirst();
        }
        for (InputReader reader : listeners) deliver(reader, line);
        if (first != null) deliver(first, line);
    }

    @Override public void run() {
        InputStream input = source == null ? System.in : source;
        try {
            if (input instanceof TerminalInputStream) {
                while (!isInterrupted()) {
                    TerminalInputStream.Line line = ((TerminalInputStream) input).readCommand();
                    if (line == null) break;
                    dispatch(line.text, line.hidden);
                }
            } else {
                BufferedReader reader = new BufferedReader(new InputStreamReader(input));
                String line;
                while (!isInterrupted() && (line = reader.readLine()) != null) dispatch(line, false);
            }
        } catch (InterruptedIOException ex) {
            interrupt();
        } catch (IOException ex) {
            if (!isInterrupted()) System.err.println("Terminal input stopped: " + ex);
        }
    }
}
