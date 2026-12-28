package com.klang.app;

import java.io.*;
import java.util.*;
import java.util.regex.*;

/* Perintah terminal. Tidak bergantung ke Android. */
class Shell {
    final File home;
    File cwd;

    Shell(File home) { this.home = home; this.cwd = home; }

    String prompt() { return cwd.getPath() + " $ "; }

    File file(String name) {
        File f = new File(name);
        return f.isAbsolute() ? f : new File(cwd, name);
    }

    static List<String> split(String line) {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("\"([^\"]*)\"|(\\S+)").matcher(line);
        while (m.find()) out.add(m.group(1) != null ? m.group(1) : m.group(2));
        return out;
    }

    /* return true kalau layar harus dibersihkan */
    boolean exec(String line) {
        List<String> a = split(line);
        if (a.isEmpty()) return false;
        PrintStream out = Klang.OUT;
        switch (a.get(0)) {
            case "cd": case "dir": cd(a.size() > 1 ? a.get(1) : null); break;
            case "ls": ls(a.size() > 1 ? file(a.get(1)) : cwd); break;
            case "pwd": out.println(cwd.getPath()); break;
            case "clear": return true;
            case "klangc": compile(a); break;
            case "klang-act": act(a); break;
            case "help":
                out.println("klangc <file>.k -i <nama>.klc   compile");
                out.println("klang-act -r <nama>.klc         jalankan");
                out.println("klang-act -p <nama>.klc         preview");
                out.println("cd / dir <folder>, ls, pwd, clear");
                break;
            default: out.println("perintah tidak dikenal: " + a.get(0) + " (ketik help)");
        }
        return false;
    }

    void cd(String to) {
        File next = to == null ? home : file(to);
        try { next = next.getCanonicalFile(); } catch (IOException ignored) { }
        if (next.isDirectory()) cwd = next;
        else Klang.OUT.println("folder tidak ada: " + to);
    }

    void ls(File dir) {
        File[] list = dir.listFiles();
        if (list == null) { Klang.OUT.println("tidak bisa membuka: " + dir); return; }
        Arrays.sort(list);
        for (File f : list) Klang.OUT.println(f.isDirectory() ? f.getName() + "/" : f.getName());
    }

    void compile(List<String> a) {
        if (a.size() != 4 || !a.get(2).equals("-i")) {
            Klang.OUT.println("pakai: klangc <file>.k -i <nama>.klc");
            return;
        }
        String in = a.get(1), out = a.get(3);
        if (!in.endsWith(".k")) { Klang.OUT.println("<!> error: file must end with .k"); return; }
        if (!out.endsWith(".klc")) out += ".klc";
        if (!file(in).isFile()) { Klang.OUT.println("file tidak ada: " + in); return; }
        Klang.compile(file(in), file(out));
    }

    void act(List<String> a) {
        if (a.size() != 3 || !(a.get(1).equals("-r") || a.get(1).equals("-p"))) {
            Klang.OUT.println("pakai: klang-act -r <nama>.klc  atau  klang-act -p <nama>.klc");
            return;
        }
        String name = a.get(2);
        if (!name.endsWith(".klc")) { Klang.OUT.println("<!> error: compile dulu, file harus .klc"); return; }
        if (!file(name).isFile()) { Klang.OUT.println("file tidak ada: " + name); return; }
        Klang.execute(file(name), a.get(1).equals("-p"));
    }
}
