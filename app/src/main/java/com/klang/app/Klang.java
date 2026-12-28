package com.klang.app;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/* Compiler klang-2.10: source .k -> token -> bytecode (.kc) -> VM */
public class Klang {
    static BufferedReader IN = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));

    static PrintStream OUT = System.out;

    static class Stopped extends RuntimeException { }

    static void compile(File source, File target) {
        guard(source.getName(), "compiling", () -> {
            String src = new String(Files.readAllBytes(source.toPath()), StandardCharsets.UTF_8);
            Compiler c = new Compiler(lex(src));
            c.compile();
            save(c, target.getPath());
            OUT.println("compile berhasil: " + target.getName());
        });
    }

    static void execute(File klc, boolean preview) {
        guard(klc.getName(), "running", () -> {
            Compiler c = load(klc.getPath());
            if (preview) c.dump();
            else new VM(c).run(c.funcs.get("main").code, new HashMap<>(), 1);
        });
    }

    interface Job { void go() throws IOException; }

    static void guard(String name, String stage, Job job) {
        try {
            job.go();
        } catch (Stopped e) {
            OUT.println("^C dihentikan");
        } catch (KError e) {
            OUT.println("<!> error (" + name + ":" + e.line + "): " + e.getMessage());
            OUT.println("1 error while " + stage + " ^~~");
        } catch (IOException e) {
            OUT.println("<!> error: cannot open or save file (" + name + ")");
        } catch (RuntimeException e) {
            OUT.println("<!> error: broken .klc file, compile it again");
        } catch (StackOverflowError | OutOfMemoryError e) {
            OUT.println("<!> error: program is too deep or too big");
        }
    }

    // ---------- FILE BYTECODE (.kc) ----------
    static final int MAGIC = 0x4B4C4E47; // "KLNG"
    static final int VERSION = 210;

    static void save(Compiler c, String path) throws IOException {
        try (DataOutputStream o = new DataOutputStream(new FileOutputStream(path))) {
            o.writeInt(MAGIC);
            o.writeInt(VERSION);
            o.writeInt(c.funcs.size());
            for (Map.Entry<String, Func> f : c.funcs.entrySet()) {
                put(o, f.getKey());
                o.writeInt(f.getValue().params.size());
                for (String[] p : f.getValue().params) put(o, p);
                o.writeInt(f.getValue().code.size());
                for (Ins x : f.getValue().code) {
                    put(o, x.op);
                    put(o, x.arg);
                    o.writeInt(x.line);
                }
            }
        }
    }

    static Compiler load(String path) throws IOException {
        try (DataInputStream i = new DataInputStream(new ByteArrayInputStream(Files.readAllBytes(Paths.get(path))))) {
            Compiler c = new Compiler(null);
            try {
                if (i.readInt() != MAGIC || i.readInt() != VERSION) throw new IllegalStateException();
                for (int n = i.readInt(); n > 0; n--) {
                    String name = (String) get(i);
                    Func f = new Func();
                    for (int k = i.readInt(); k > 0; k--) f.params.add((String[]) get(i));
                    for (int k = i.readInt(); k > 0; k--) {
                        String op = (String) get(i);
                        Object arg = get(i);
                        f.code.add(new Ins(op, arg, i.readInt()));
                    }
                    c.funcs.put(name, f);
                }
                if (!c.funcs.containsKey("main")) throw new IllegalStateException();
            } catch (EOFException e) { throw new IllegalStateException(); }
            return c;
        }
    }

    static void put(DataOutputStream o, Object v) throws IOException {
        if (v == null) o.writeByte(0);
        else if (v instanceof String) {
            byte[] b = ((String) v).getBytes(StandardCharsets.UTF_8);
            o.writeByte(1); o.writeInt(b.length); o.write(b);
        } else if (v instanceof Long) { o.writeByte(2); o.writeLong((Long) v); }
        else if (v instanceof Double) { o.writeByte(3); o.writeDouble((Double) v); }
        else if (v instanceof Boolean) { o.writeByte(4); o.writeBoolean((Boolean) v); }
        else if (v instanceof Integer) { o.writeByte(5); o.writeInt((Integer) v); }
        else {
            Object[] a = (Object[]) v;
            o.writeByte(v instanceof String[] ? 6 : 7); o.writeInt(a.length);
            for (Object x : a) put(o, x);
        }
    }

    static Object get(DataInputStream i) throws IOException {
        int tag = i.readByte();
        switch (tag) {
            case 0: return null;
            case 1: {
                int n = i.readInt();
                if (n < 0 || n > i.available()) throw new IllegalStateException();
                byte[] b = new byte[n];
                i.readFully(b);
                return new String(b, StandardCharsets.UTF_8);
            }
            case 2: return i.readLong();
            case 3: return i.readDouble();
            case 4: return i.readBoolean();
            case 5: return i.readInt();
            case 6: case 7: {
                int n = i.readInt();
                if (n < 0 || n > i.available()) throw new IllegalStateException();
                Object[] a = tag == 6 ? new String[n] : new Object[n];
                for (int k = 0; k < n; k++) a[k] = get(i);
                return a;
            }
            default: throw new IllegalStateException();
        }
    }

    static class KError extends RuntimeException {
        final int line;
        KError(int line, String msg) { super(msg); this.line = line; }
    }

    // ---------- LEXER ----------
    static class Token {
        final String type, text;
        final int line;
        int col; // posisi di baris, buat cek jorokan
        Token(String type, String text, int line) { this.type = type; this.text = text; this.line = line; col = -1; }
    }

    static List<Token> lex(String s) {
        List<Token> out = new ArrayList<>();
        int i = 0, line = 1, n = s.length(), lineStart = 0;
        while (i < n) {
            int begin = i;
            char c = s.charAt(i);
            if (c == '\n') { line++; i++; lineStart = i; }
            else if (Character.isWhitespace(c) || c == '\uFEFF') i++;
            else if (c == '#' || s.startsWith("//", i)) { while (i < n && s.charAt(i) != '\n') i++; }
            else if (Character.isLetter(c) || c == '_') {
                int j = i;
                while (i < n && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_')) i++;
                out.add(new Token("id", s.substring(j, i), line));
            } else if (Character.isDigit(c)) {
                int j = i;
                while (i < n && Character.isDigit(s.charAt(i))) i++;
                if (i + 1 < n && s.charAt(i) == '.' && Character.isDigit(s.charAt(i + 1))) {
                    i++;
                    while (i < n && Character.isDigit(s.charAt(i))) i++;
                }
                out.add(new Token("num", s.substring(j, i), line));
            } else if (c == '"') {
                StringBuilder b = new StringBuilder();
                i++;
                while (i < n && s.charAt(i) != '"' && s.charAt(i) != '\n') {
                    if (s.charAt(i) == '\\' && i + 1 < n) {
                        char e = s.charAt(++i);
                        b.append(e == 'n' ? '\n' : e == 't' ? '\t' : e);
                    } else b.append(s.charAt(i));
                    i++;
                }
                if (i >= n || s.charAt(i) != '"') throw new KError(line, "unclosed string");
                i++;
                out.add(new Token("str", b.toString(), line));
            } else {
                String two = i + 1 < n ? s.substring(i, i + 2) : "";
                if (Arrays.asList("==", "!=", "<=", ">=", "&&", "||", "++", "--", "+=", "-=").contains(two)) {
                    out.add(new Token("sym", two, line));
                    i += 2;
                } else if ("+-*/%=<>!(){}[];:,.".indexOf(c) >= 0) {
                    out.add(new Token("sym", String.valueOf(c), line));
                    i++;
                } else throw new KError(line, "unknown character '" + c + "'");
            }
            if (out.size() > 0 && out.get(out.size() - 1).col < 0) out.get(out.size() - 1).col = begin - lineStart;
        }
        out.add(new Token("eof", "end of file", line));
        return out;
    }

    // ---------- COMPILER ----------
    static class Ins {
        final String op;
        Object arg;
        final int line;
        Ins(String op, Object arg, int line) { this.op = op; this.arg = arg; this.line = line; }
    }

    static class Func {
        final List<String[]> params = new ArrayList<>(); // {type, name}
        final List<Ins> code = new ArrayList<>();
    }

    static class Compiler {
        final List<Token> t;
        int p = 0, depth = 0;
        final Set<String> libs = new HashSet<>();
        final Map<String, Func> funcs = new LinkedHashMap<>();
        List<Ins> code = new ArrayList<>();

        Compiler(List<Token> t) { this.t = t; }

        Token peek() { return t.get(p); }
        Token peek(int k) { return t.get(Math.min(p + k, t.size() - 1)); }
        boolean is(String s) { return !peek().type.equals("str") && peek().text.equals(s); }
        boolean is(int k, String s) { return !peek(k).type.equals("str") && peek(k).text.equals(s); }
        boolean eat(String s) { if (is(s)) { p++; return true; } return false; }
        Token need(String s) {
            if (!is(s)) {
                // ';' yang lupa dilaporkan di baris sebelumnya
                int line = s.equals(";") && p > 0 ? t.get(p - 1).line : peek().line;
                throw new KError(line, "expected '" + s + "' but found '" + peek().text + "'");
            }
            return t.get(p++);
        }
        String ident() {
            if (!peek().type.equals("id")) throw new KError(peek().line, "expected a name but found '" + peek().text + "'");
            return t.get(p++).text;
        }
        int emit(String op, Object arg, int line) { code.add(new Ins(op, arg, line)); return code.size() - 1; }
        void patch(int at) { code.get(at).arg = code.size(); }
        void lib(String name, int line) {
            if (!libs.contains(name)) throw new KError(line, "missing 'Using " + name + ";'");
        }

        void compile() {
            if (is("using")) throw new KError(peek().line, "write 'Using' with a capital U");
            if (!(is("Using") && is(1, "screenio")))
                throw new KError(peek().line, "program must start with 'Using screenio;'");
            while (eat("Using")) {
                int line = peek().line;
                String l = ident();
                if (!Arrays.asList("screenio", "variable", "kmath", "krandint", "ktimes").contains(l))
                    throw new KError(line, "unknown library '" + l + "'");
                libs.add(l);
                need(";");
            }
            while (!peek().type.equals("eof")) {
                if (is("using") || is("Using"))
                    throw new KError(peek().line, "'Using' must be at the top of the file");
                if (!is("fclass")) throw new KError(peek().line, "code must be inside a function, start with 'fclass main() {'");
                function();
            }
            if (!funcs.containsKey("main")) throw new KError(peek().line, "missing gate 'fclass main() {'");
            if (!funcs.get("main").params.isEmpty()) throw new KError(1, "main() takes no arguments");
        }

        void block() {
            need("{");
            depth++;
            while (!is("}")) {
                if (peek().type.equals("eof")) throw new KError(peek().line, "missing '}'");
                statement();
            }
            depth--;
            p++;
        }

        void statement() {
            Token tk = peek();
            int line = tk.line;
            String w = tk.type.equals("id") ? tk.text : "";
            if (w.equals("using") || w.equals("Using"))
                throw new KError(line, "'Using' must be outside fclass, at the top of the file");
            if (w.equals("if")) { ifStatement(); return; }
            if (w.equals("elif") || w.equals("else")) throw new KError(line, "'" + w + "' without 'if'");
            if (w.equals("while")) {
                p++; need("(");
                int start = code.size();
                expr(); need(")");
                int out = emit("JMPF", null, line);
                block();
                emit("JMP", start, line);
                patch(out);
                return;
            }
            if (w.equals("for")) { forStatement(); return; }
            if (w.equals("fclass")) { function(); return; }
            simple();
            // ';' boleh dilewat setelah blok array list
            if (t.get(p - 1).text.equals("}")) eat(";");
            else need(";");
            if (w.equals("print")) timing(tk.col);
        }

        boolean isTiming() { return (is("delay") || is("sleep")) && is(1, "."); }

        // delay/sleep yang menjorok di bawah text.println
        void timing(int printCol) {
            if (!isTiming()) return;
            Token tk = t.get(p);
            int line = tk.line;
            lib("ktimes", line);
            if (tk.col <= printCol) throw new KError(line, tk.text + ".times must be indented under print.line");
            p += 2; need("times"); need("(");
            if (!eat("millisecond") && !eat("ms")) throw new KError(line, "use millisecond(...)");
            boolean typing = tk.text.equals("delay");
            // PRINT / WRITE diganti TYPE / TYPEW
            String kind = typing && code.remove(code.size() - 1).op.equals("WRITE") ? "TYPEW" : "TYPE";
            need("("); expr(); need(")"); need(")"); need(";");
            emit(typing ? kind : "SLEEP", null, line);
            if (isTiming()) throw new KError(peek().line, "use only one of delay or sleep for each print.line");
        }

        void ifStatement() {
            List<Integer> ends = new ArrayList<>();
            do {
                int line = peek().line;
                p++; need("("); expr(); need(")");
                int next = emit("JMPF", null, line);
                block();
                ends.add(emit("JMP", null, line));
                patch(next);
            } while (is("elif"));
            if (eat("else")) block();
            for (int e : ends) patch(e);
        }

        // for (kondisi) {..}  atau  for (awal; kondisi; langkah) {..}
        void forStatement() {
            int line = peek().line;
            p++; need("(");
            boolean three = false;
            for (int k = p, d = 0; k < t.size() - 1 && d >= 0; k++) {
                Token x = t.get(k);
                if (x.type.equals("str")) continue;
                if (x.text.equals("(")) d++;
                else if (x.text.equals(")")) d--;
                else if (x.text.equals(";")) { three = true; break; }
            }
            List<Ins> step = new ArrayList<>();
            if (three) { simple(); need(";"); }
            int start = code.size();
            expr();
            int out = emit("JMPF", null, line);
            if (three) {
                need(";");
                List<Ins> keep = code;
                code = step;
                simple();
                code = keep;
            }
            need(")");
            block();
            code.addAll(step);
            emit("JMP", start, line);
            patch(out);
        }

        void function() {
            int line = peek().line;
            if (depth > 0) throw new KError(line, "fclass cannot be inside a block");
            p++;
            String name = ident();
            if (funcs.containsKey(name)) throw new KError(line, "function '" + name + "' already exists");
            Func f = new Func();
            funcs.put(name, f);
            need("(");
            while (!is(")")) {
                String type = ident(), pname;
                if (isType(type)) pname = ident();
                else { pname = type; type = "any"; }
                f.params.add(new String[]{type, pname});
                if (!eat(",")) break;
            }
            need(")");
            code = f.code;
            block();
        }

        static boolean isType(String s) { return s.equals("int") || s.equals("str") || s.equals("float") || s.equals("double"); }

        // satu perintah tanpa ';'
        void simple() {
            Token tk = peek();
            int line = tk.line;
            if (tk.type.equals("id")) {
                String w = tk.text;
                if (isType(w)) {
                    lib("variable", line);
                    p++;
                    String name = ident();
                    if (eat("=")) expr(); else emit("PUSH", null, line);
                    emit("DECL", new String[]{w, name}, line);
                    return;
                }
                if (w.equals("text") && is(1, "."))
                    throw new KError(line, "text.println is old, use print.line(...)");
                if (w.equals("print") && is(1, ".")) {
                    p += 2; need("line");
                    boolean stay = eat("!");
                    need("(");
                    if (is(")")) emit("PUSH", "", line); else expr();
                    need(")");
                    emit(stay ? "WRITE" : "PRINT", null, line);
                    return;
                }
                if (w.equals("inputln")) {
                    p++; need("(");
                    expr();
                    if (!eat(",")) throw new KError(line, "use inputln(\"...\", name);");
                    emit("WRITE", null, line);
                    String name = ident();
                    need(")");
                    emit("INPUT", name, line);
                    return;
                }
                if ((w.equals("delay") || w.equals("sleep")) && is(1, "."))
                    throw new KError(line, w + ".times must be written under print.line");
                if (w.equals("rand") && is(1, "(") && is(2, "%")) {
                    lib("krandint", line);
                    p += 3; need(")"); need("=");
                    expr();
                    emit("RAND", null, line);
                    emit("SET", "rand", line);
                    return;
                }
                if (is(1, ".") && is(2, "rand")) { // nomor.rand = ...
                    lib("krandint", line);
                    p += 3; need("=");
                    expr();
                    emit("STORE", w, line);
                    return;
                }
                if (is(1, "(")) { // panggil fungsi
                    p += 2;
                    int count = 0;
                    while (!is(")")) {
                        expr(); count++;
                        if (!eat(",")) break;
                    }
                    need(")");
                    emit("CALL", new Object[]{w, count}, line);
                    return;
                }
                if (is(1, "{")) { // array / array list
                    lib("variable", line);
                    p += 2;
                    collection(w, line);
                    return;
                }
                if (is(1, "=")) {
                    p += 2; expr();
                    emit("STORE", w, line);
                    return;
                }
                if (is(1, "+=") || is(1, "-=") || is(1, "++") || is(1, "--")) {
                    String op = peek(1).text.substring(0, 1);
                    boolean one = is(1, "++") || is(1, "--");
                    p += 2;
                    emit("LOAD", w, line);
                    if (one) emit("PUSH", 1L, line); else expr();
                    emit(op, null, line);
                    emit("STORE", w, line);
                    return;
                }
                if (is(1, "[")) {
                    int begin = p;
                    p += 2; expr(); need("]");
                    if (eat("=")) {
                        expr();
                        emit("SETAT", w, line);
                        return;
                    }
                    p = begin; // bukan isi array, ulangi sebagai hitungan
                }
            }
            // kmath: hitungan(namaHasil);
            expr();
            if (!is("(")) throw new KError(line, "unknown statement, did you mean 'hitungan(hasil);'?");
            lib("kmath", line);
            p++;
            String name = ident();
            need(")");
            emit("SET", name, line);
        }

        void collection(String name, int line) {
            int count = 0;
            boolean map = !is("}") && is(1, ":");
            while (!is("}")) {
                expr();
                if (map) { need(":"); expr(); }
                count++;
                if (!eat(",") && !eat(";")) break;
            }
            need("}");
            emit(map ? "MAP" : "LIST", count, line);
            emit("SET", name, line);
        }

        static final String[][] LEVELS = {
            {"||"}, {"&&"}, {"==", "!="}, {"<", ">", "<=", ">="}, {"+", "-"}, {"*", "/", "%"}
        };

        void expr() { binary(0); }

        void binary(int level) {
            if (level == LEVELS.length) { unary(); return; }
            binary(level + 1);
            while (!peek().type.equals("str") && Arrays.asList(LEVELS[level]).contains(peek().text)) {
                Token op = t.get(p++);
                if (level < 2) { // && dan || berhenti lebih awal
                    int j = emit(level == 0 ? "OR" : "AND", null, op.line);
                    binary(level + 1);
                    emit("BOOL", null, op.line);
                    patch(j);
                } else {
                    binary(level + 1);
                    emit(op.text, null, op.line);
                }
            }
        }

        void unary() {
            int line = peek().line;
            if (eat("!")) { unary(); emit("NOT", null, line); }
            else if (eat("-")) { unary(); emit("NEG", null, line); }
            else primary();
        }

        void primary() {
            Token tk = t.get(p++);
            if (tk.type.equals("num")) {
                try {
                    Object v = tk.text.contains(".") ? (Object) Double.parseDouble(tk.text) : (Object) Long.parseLong(tk.text);
                    emit("PUSH", v, tk.line);
                } catch (NumberFormatException e) { throw new KError(tk.line, "number too big"); }
            } else if (tk.type.equals("str")) emit("PUSH", tk.text, tk.line);
            else if (tk.text.equals("(")) { expr(); need(")"); }
            else if (tk.text.equals("true")) emit("PUSH", true, tk.line);
            else if (tk.text.equals("false")) emit("PUSH", false, tk.line);
            else if (tk.text.equals("null")) throw new KError(tk.line, "null is gone, write 'str name;' for an empty variable");
            else if (tk.type.equals("id")) {
                emit("LOAD", tk.text, tk.line);
                if (eat("[")) { expr(); need("]"); emit("AT", null, tk.line); }
                else if (is(".") && is(1, "length")) { p += 2; emit("LEN", null, tk.line); }
            } else throw new KError(tk.line, "unexpected '" + tk.text + "'");
        }

        void dump() {
            for (Map.Entry<String, Func> f : funcs.entrySet()) dump("fclass " + f.getKey(), f.getValue().code);
        }

        void dump(String title, List<Ins> list) {
            OUT.println("== " + title + " ==");
            for (int i = 0; i < list.size(); i++) {
                Ins x = list.get(i);
                Object a = x.arg;
                if (a instanceof String[]) a = String.join(" ", (String[]) a);
                if (a instanceof Object[]) a = ((Object[]) a)[0] + " " + ((Object[]) a)[1];
                OUT.println(i + "\t" + x.op + (a == null ? "" : " " + a));
            }
        }
    }

    // ---------- VIRTUAL MACHINE ----------
    static class VM {
        final Compiler c;
        final Map<String, Object> globals = new HashMap<>();
        final Random random = new Random();

        VM(Compiler c) { this.c = c; }

        Map<String, Object> scope(Map<String, Object> local, String name) {
            if (local.containsKey(name)) return local;
            return globals.containsKey(name) ? globals : null;
        }

        @SuppressWarnings("unchecked")
        void run(List<Ins> code, Map<String, Object> local, int depth) {
            Deque<Object> st = new ArrayDeque<>();
            Object NIL = Null.V;
            Map<String, Object> mine = depth == 0 ? globals : local;
            for (int pc = 0; pc < code.size(); pc++) {
                if (Thread.currentThread().isInterrupted()) throw new Stopped();
                Ins x = code.get(pc);
                int line = x.line;
                switch (x.op) {
                    case "PUSH": st.push(x.arg == null ? NIL : x.arg); break;
                    case "LOAD": {
                        Map<String, Object> s = scope(local, (String) x.arg);
                        if (s == null) throw new KError(line, "unknown variable '" + x.arg + "'");
                        st.push(s.get(x.arg));
                        break;
                    }
                    case "DECL": {
                        String[] d = (String[]) x.arg;
                        mine.put(d[1], typed(d[0], st.pop(), line));
                        break;
                    }
                    case "SET": mine.put((String) x.arg, st.pop()); break;
                    case "STORE": {
                        Map<String, Object> s = scope(local, (String) x.arg);
                        if (s == null) throw new KError(line, "variable '" + x.arg + "' is not declared");
                        s.put((String) x.arg, st.pop());
                        break;
                    }
                    case "PRINT": OUT.println(show(st.pop())); break;
                    case "WRITE": OUT.print(show(st.pop())); OUT.flush(); break;
                    case "INPUT": {
                        String name = (String) x.arg;
                        Map<String, Object> s = scope(local, name);
                        if (s == null) throw new KError(line, "variable '" + name + "' is not declared");
                        String in;
                        try { in = IN.readLine(); } catch (IOException e) { throw new Stopped(); }
                        if (in == null) throw new KError(line, "no more input");
                        Object old = s.get(name), v = in;
                        if (!(old instanceof String || old == Null.V)) v = number(in);
                        if (old instanceof Long && !(v instanceof Long)) throw new KError(line, "expected a whole number");
                        if (old instanceof Double) {
                            if (!(v instanceof Long || v instanceof Double)) throw new KError(line, "expected a number");
                            v = ((Number) v).doubleValue();
                        }
                        s.put(name, v);
                        break;
                    }
                    case "TYPE":
                    case "TYPEW": {
                        long ms = whole(st.pop(), line);
                        if (ms < 0) throw new KError(line, "time cannot be negative");
                        String text = show(st.pop());
                        for (int i = 0; i < text.length(); ) {
                            int ch = text.codePointAt(i);
                            OUT.print(Character.toChars(ch));
                            OUT.flush();
                            i += Character.charCount(ch);
                            try { Thread.sleep(ms); } catch (InterruptedException e) { throw new Stopped(); }
                        }
                        if (x.op.equals("TYPE")) OUT.println();
                        break;
                    }
                    case "SLEEP": {
                        long ms = whole(st.pop(), line);
                        if (ms < 0) throw new KError(line, "time cannot be negative");
                        OUT.flush();
                        try { Thread.sleep(ms); } catch (InterruptedException e) { throw new Stopped(); }
                        break;
                    }
                    case "RAND": {
                        long max = whole(st.pop(), line);
                        if (max < 0 || max >= Integer.MAX_VALUE) throw new KError(line, "bad random limit");
                        st.push((long) random.nextInt((int) max + 1));
                        break;
                    }
                    case "LIST": {
                        LinkedList<Object> items = new LinkedList<>();
                        for (int i = 0; i < (Integer) x.arg; i++) items.addFirst(st.pop());
                        st.push(new ArrayList<>(items));
                        break;
                    }
                    case "MAP": {
                        LinkedList<Object[]> pairs = new LinkedList<>();
                        for (int i = 0; i < (Integer) x.arg; i++) {
                            Object v = st.pop(), k = st.pop();
                            pairs.addFirst(new Object[]{k, v});
                        }
                        Map<Object, Object> m = new LinkedHashMap<>();
                        for (Object[] kv : pairs) m.put(kv[0], kv[1]);
                        st.push(m);
                        break;
                    }
                    case "AT": {
                        Object key = st.pop(), box = st.pop();
                        if (box instanceof List) {
                            List<Object> l = (List<Object>) box;
                            st.push(l.get(index(key, l.size(), line)));
                        } else if (box instanceof Map) {
                            Object v = ((Map<Object, Object>) box).get(key);
                            if (v == null) throw new KError(line, "key '" + show(key) + "' not found");
                            st.push(v);
                        } else throw new KError(line, "this is not an array");
                        break;
                    }
                    case "SETAT": {
                        Object v = st.pop(), key = st.pop();
                        Map<String, Object> s = scope(local, (String) x.arg);
                        Object box = s == null ? null : s.get(x.arg);
                        if (box instanceof List) {
                            List<Object> l = (List<Object>) box;
                            l.set(index(key, l.size(), line), v);
                        } else if (box instanceof Map) ((Map<Object, Object>) box).put(key, v);
                        else throw new KError(line, "'" + x.arg + "' is not an array");
                        break;
                    }
                    case "LEN": {
                        Object v = st.pop();
                        if (v instanceof List) st.push((long) ((List<?>) v).size());
                        else if (v instanceof Map) st.push((long) ((Map<?, ?>) v).size());
                        else if (v instanceof String) st.push((long) ((String) v).length());
                        else throw new KError(line, "this value has no length");
                        break;
                    }
                    case "CALL": {
                        Object[] a = (Object[]) x.arg;
                        Func f = c.funcs.get(a[0]);
                        if (f == null) throw new KError(line, "unknown function '" + a[0] + "'");
                        if (f.params.size() != (Integer) a[1])
                            throw new KError(line, a[0] + " needs " + f.params.size() + " argument(s)");
                        if (depth >= 500) throw new KError(line, "too much recursion");
                        Map<String, Object> vars = new HashMap<>();
                        for (int i = f.params.size() - 1; i >= 0; i--)
                            vars.put(f.params.get(i)[1], typed(f.params.get(i)[0], st.pop(), line));
                        run(f.code, vars, depth + 1);
                        break;
                    }
                    case "JMP": pc = (Integer) x.arg - 1; break;
                    case "JMPF": if (!bool(st.pop(), line)) pc = (Integer) x.arg - 1; break;
                    case "AND": if (!bool(st.pop(), line)) { st.push(false); pc = (Integer) x.arg - 1; } break;
                    case "OR": if (bool(st.pop(), line)) { st.push(true); pc = (Integer) x.arg - 1; } break;
                    case "BOOL": st.push(bool(st.pop(), line)); break;
                    case "NOT": st.push(!bool(st.pop(), line)); break;
                    case "NEG": {
                        Object v = st.pop();
                        if (v instanceof Long) st.push(-(Long) v);
                        else if (v instanceof Double) st.push(-(Double) v);
                        else throw new KError(line, "expected a number");
                        break;
                    }
                    default: {
                        Object b = st.pop(), a = st.pop();
                        st.push(math(x.op, a, b, line));
                    }
                }
            }
        }

        static Object math(String op, Object a, Object b, int line) {
            boolean nums = (a instanceof Long || a instanceof Double) && (b instanceof Long || b instanceof Double);
            if (op.equals("==") || op.equals("!=")) {
                boolean same = nums ? ((Number) a).doubleValue() == ((Number) b).doubleValue() : a.equals(b);
                return op.equals("==") == same;
            }
            if (op.equals("+") && (a instanceof String || b instanceof String)) return show(a) + show(b);
            if (!nums) throw new KError(line, "'" + op + "' needs numbers");
            if (a instanceof Long && b instanceof Long) {
                long x = (Long) a, y = (Long) b;
                if ((op.equals("/") || op.equals("%")) && y == 0) throw new KError(line, "division by zero");
                switch (op) {
                    case "+": return x + y;
                    case "-": return x - y;
                    case "*": return x * y;
                    case "/": return x / y;
                    case "%": return x % y;
                    case "<": return x < y;
                    case ">": return x > y;
                    case "<=": return x <= y;
                    default: return x >= y;
                }
            }
            double x = ((Number) a).doubleValue(), y = ((Number) b).doubleValue();
            switch (op) {
                case "+": return x + y;
                case "-": return x - y;
                case "*": return x * y;
                case "/": return x / y;
                case "%": return x % y;
                case "<": return x < y;
                case ">": return x > y;
                case "<=": return x <= y;
                default: return x >= y;
            }
        }

        static Object typed(String type, Object v, int line) {
            if (type.equals("any")) return v;
            if (v == Null.V)
                return type.equals("str") ? (Object) "" : type.equals("int") ? (Object) 0L : (Object) 0.0;
            if (type.equals("str") && v instanceof String) return v;
            if (type.equals("int") && v instanceof Long) return v;
            if ((type.equals("float") || type.equals("double")) && (v instanceof Long || v instanceof Double))
                return ((Number) v).doubleValue();
            throw new KError(line, "value is not " + type);
        }

        static Object number(String s) {
            try { return Long.parseLong(s.trim()); } catch (NumberFormatException ignored) { }
            try { return Double.parseDouble(s.trim()); } catch (NumberFormatException ignored) { }
            return s;
        }

        static long whole(Object v, int line) {
            if (v instanceof Long) return (Long) v;
            throw new KError(line, "expected a whole number");
        }

        static int index(Object key, int size, int line) {
            long i = whole(key, line);
            if (i < 0 || i >= size) throw new KError(line, "index " + i + " out of range");
            return (int) i;
        }

        static boolean bool(Object v, int line) {
            if (v instanceof Boolean) return (Boolean) v;
            throw new KError(line, "condition must be true or false");
        }

        static String show(Object v) { return String.valueOf(v); }
    }

    enum Null {
        V;
        @Override public String toString() { return "null"; }
    }
}
