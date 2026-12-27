// Transpiler bahasa K (klang-1.2) ke JavaScript. Berhenti di error pertama.
var KTranspiler = (function () {
  var TYPES = ['int', 'float', 'str', 'bool'];
  var RESERVED = TYPES.concat(['using', 'if', 'elif', 'else', 'while', 'for', 'fn', 'textout', 'ichar', 'nl', 'true', 'false', 'null']);
  var LEVELS = [['||'], ['&&'], ['==', '!=', '='], ['<', '>', '<=', '>='], ['+', '-'], ['*', '/', '%']];

  function KError(line, msg) { this.line = line; this.msg = msg; }

  function lex(src) {
    var re = /(\r?\n)|([ \t\r\uFEFF]+)|(#[^\n]*)|([A-Za-z_]\w*)|(\d+(?:\.\d+)?)|("(?:\\.|[^"\\\n])*")|(==|!=|<=|>=|&&|\|\||\+\+|--|\+=|-=|[+\-*\/%=<>!(){};])|(")|([\s\S])/g;
    var out = [], line = 1, m;
    while ((m = re.exec(src))) {
      if (m[1]) line++;
      else if (m[4]) out.push({ type: 'id', text: m[4], line: line });
      else if (m[5]) out.push({ type: 'num', text: m[5], line: line });
      else if (m[6]) {
        var s = m[6].slice(1, -1).replace(/\\(.)/g, function (_, c) { return c === 'n' ? '\n' : c === 't' ? '\t' : c; });
        out.push({ type: 'str', text: s, line: line });
      } else if (m[7]) out.push({ type: 'sym', text: m[7], line: line });
      else if (m[8]) throw new KError(line, "expected '\"' to close the text");
      else if (m[9]) throw new KError(line, "unknown symbol '" + m[9] + "'");
    }
    out.push({ type: 'eof', text: 'end of file', line: line });
    return out;
  }

  function translate(src) {
    var t = lex(src), p = 0, count = 0, depth = 0, inFn = false;
    var scopes = [Object.create(null)], fns = Object.create(null), calls = [], libs = {};

    function peek() { return t[p]; }
    function next() { var x = t[p]; if (p < t.length - 1) p++; return x; }
    function is(s) { return t[p].type !== 'str' && t[p].text === s; }
    function eat(s) { if (is(s)) { next(); return true; } return false; }
    function need(s) {
      if (!is(s)) {
        var found = peek().text === 'textout' ? 'textout!' : peek().text;
        var line = s === ';' && p > 0 ? t[p - 1].line : peek().line;
        throw new KError(line, "expected '" + s + "' before '" + found + "'");
      }
      return next();
    }
    function lib(name, line) { if (!libs[name]) throw new KError(line, "expected 'using " + name + "'"); }
    function newName() {
      var x = next();
      if (x.type !== 'id' || RESERVED.indexOf(x.text) >= 0) throw new KError(x.line, "'" + x.text + "' is not a valid name");
      return x;
    }
    function find(tok) {
      for (var i = scopes.length - 1; i >= 0; i--) if (scopes[i][tok.text]) return scopes[i][tok.text];
      throw new KError(tok.line, "'" + tok.text + "' vars is not generated");
    }
    function show(e) { return e.type === 'float' ? '$.f(' + e.js + ')' : e.js; }
    function fit(type, e, line) {
      if (e.type === type || e.type === 'null' || (type === 'float' && e.type === 'int')) return e.js;
      var what = e.lit !== undefined ? e.lit : 'value';
      throw new KError(line, "'" + what + "' is " + e.type + " not for " + type);
    }

    function binary(op, a, b, line) {
      if (op === '=') op = '==';
      var num = function (x) { return x.type === 'int' || x.type === 'float'; };
      var bad = function () { throw new KError(line, "cannot use '" + op + "' on " + a.type + " and " + b.type); };
      if (op === '||' || op === '&&') {
        if (a.type !== 'bool' || b.type !== 'bool') bad();
        return { type: 'bool', js: '($.v(' + a.js + ',' + line + ')' + op + '$.v(' + b.js + ',' + line + '))' };
      }
      if (op === '==' || op === '!=') {
        if (!(a.type === b.type || (num(a) && num(b)) || a.type === 'null' || b.type === 'null')) bad();
        return { type: 'bool', js: '(' + a.js + (op === '==' ? '===' : '!==') + b.js + ')' };
      }
      if (op === '+' && (a.type === 'str' || b.type === 'str')) return { type: 'str', js: '(""+' + show(a) + '+' + show(b) + ')' };
      if (!num(a) || !num(b)) bad();
      var x = '$.v(' + a.js + ',' + line + ')', y = '$.v(' + b.js + ',' + line + ')';
      if ('< > <= >='.split(' ').indexOf(op) >= 0) return { type: 'bool', js: '(' + x + op + y + ')' };
      var type = a.type === 'int' && b.type === 'int' ? 'int' : 'float';
      if (op === '/' || op === '%') y = '$.z(' + y + ',' + line + ')';
      var js = '(' + x + op + y + ')';
      if (type === 'int') js = '$.i(' + js + ',' + line + ')';
      return { type: type, js: js };
    }

    function expr(cond, n) {
      n = n || 0;
      if (n === LEVELS.length) return unary(cond);
      var left = expr(cond, n + 1);
      while (peek().type === 'sym' && LEVELS[n].indexOf(peek().text) >= 0 && (cond || peek().text !== '=')) {
        var op = next();
        left = binary(op.text, left, expr(cond, n + 1), op.line);
      }
      return left;
    }

    function unary(cond) {
      var x = next();
      if (x.type === 'str') return { type: 'str', js: JSON.stringify(x.text), lit: x.text };
      if (x.type === 'num') {
        if (x.text.indexOf('.') < 0 && !Number.isSafeInteger(Number(x.text))) throw new KError(x.line, 'number is too big');
        return { type: x.text.indexOf('.') < 0 ? 'int' : 'float', js: String(Number(x.text)), lit: x.text };
      }
      if (x.text === 'true' || x.text === 'false') return { type: 'bool', js: x.text, lit: x.text };
      if (x.text === 'null') return { type: 'null', js: 'null' };
      if (x.text === '(') { var e = expr(cond); need(')'); return { type: e.type, js: '(' + e.js + ')' }; }
      if (x.text === '!') {
        var b = unary(cond);
        if (b.type !== 'bool') throw new KError(x.line, "'!' needs true or false");
        return { type: 'bool', js: '(!$.v(' + b.js + ',' + x.line + '))' };
      }
      if (x.text === '-') {
        var m = unary(cond);
        if (m.type !== 'int' && m.type !== 'float') throw new KError(x.line, "'-' needs numbers");
        return { type: m.type, js: '(-$.v(' + m.js + ',' + x.line + '))' };
      }
      if (x.type === 'id') { var v = find(x); return { type: v.type, js: v.js }; }
      throw new KError(x.line, "unexpected '" + x.text + "'");
    }

    function condition() {
      var line = need('(').line, e = expr(true);
      need(')');
      if (e.type !== 'bool') throw new KError(line, 'condition must be true or false');
      return '$.v(' + e.js + ',' + line + ')';
    }

    function block() {
      need('{');
      scopes.push(Object.create(null));
      depth++;
      var js = '';
      while (!is('}') && peek().type !== 'eof') js += statement();
      need('}');
      depth--;
      scopes.pop();
      return '{\n' + js + '}';
    }

    // deklarasi, pengisian variabel, atau panggilan fungsi (tanpa titik koma)
    function simple() {
      var x = next();
      if (TYPES.indexOf(x.text) >= 0) {
        lib('variable', x.line);
        var name = newName();
        need('=');
        var e = expr(false);
        var scope = scopes[scopes.length - 1];
        if (scope[name.text]) throw new KError(name.line, "'" + name.text + "' vars is already generated");
        var v = scope[name.text] = { type: x.text, js: 'v' + (++count) };
        return 'var ' + v.js + '=' + fit(x.text, e, x.line);
      }
      if (x.type !== 'id' || RESERVED.indexOf(x.text) >= 0) throw new KError(x.line, "unknown command '" + x.text + "'");
      if (eat('(')) {
        need(')');
        calls.push(x);
        return 'f_' + x.text + '()';
      }
      var target = find(x), op = next(), value;
      if (op.text === '=') value = expr(false);
      else if (op.text === '++' || op.text === '--') value = binary(op.text[0], target, { type: 'int', js: '1' }, op.line);
      else if (op.text === '+=' || op.text === '-=') value = binary(op.text[0], target, expr(false), op.line);
      else throw new KError(x.line, "unknown command '" + x.text + "'");
      return target.js + '=' + fit(target.type, value, x.line);
    }

    function ifRest() {
      var c = condition(), js = 'if(' + c + ')' + block();
      if (eat('elif')) js += 'else ' + ifRest();
      else if (eat('else')) js += 'else' + block();
      return js;
    }

    function statement() {
      var line = peek().line;
      if (is('{')) return block() + '\n';
      if (eat('if')) return ifRest() + '\n';
      if (eat('while')) {
        var c = condition();
        return 'while(' + c + '){$.loop(' + line + ');\n' + block() + '}\n';
      }
      if (eat('for')) {
        need('(');
        scopes.push(Object.create(null));
        var init = simple(); need(';');
        var test = expr(true); need(';');
        if (test.type !== 'bool') throw new KError(line, 'condition must be true or false');
        var step = simple(); need(')');
        var body = block();
        scopes.pop();
        return 'for(' + init + ';$.v(' + test.js + ',' + line + ');' + step + '){$.loop(' + line + ');\n' + body + '}\n';
      }
      if (eat('fn')) {
        if (depth > 0 || inFn) throw new KError(line, "'fn' cannot be inside a block");
        var name = newName();
        if (fns[name.text]) throw new KError(name.line, "'" + name.text + "' function is already generated");
        fns[name.text] = true;
        need('('); need(')');
        inFn = true;
        var fnBody = block();
        inFn = false;
        return 'function f_' + name.text + '()' + fnBody + '\n';
      }
      if (eat('textout')) {
        lib('screenio', line);
        need('!'); need('(');
        var e = expr(false);
        need(')');
        var nl = eat('nl');
        need(';');
        return '$.out(' + show(e) + (nl ? ',true' : '') + ');\n';
      }
      if (eat('ichar')) {
        lib('screenio', line);
        need('(');
        var id = newName(), v = find(id);
        need(')'); need(';');
        return v.js + '=$.in("' + v.type + '",' + line + ');\n';
      }
      var s = simple();
      need(';');
      return s + ';\n';
    }

    if (!is('using') || t[p + 1].text !== 'screenio' || peek().line !== 1) throw new KError(1, "first line must be 'using screenio'");
    while (eat('using')) {
      var l = next();
      if (l.text !== 'screenio' && l.text !== 'variable') throw new KError(l.line, "'" + l.text + "' library is not found");
      libs[l.text] = true;
      eat(';');
    }
    var js = '';
    while (peek().type !== 'eof') js += statement();
    calls.forEach(function (c) {
      if (!fns[c.text]) throw new KError(c.line, "'" + c.text + "' function is not generated");
    });
    return js;
  }

  function runtime(ask) {
    var out = '', loops = 0;
    var $ = {
      text: function () { return out; },
      out: function (v, nl) {
        out += String(v) + (nl ? '\n' : '');
        if (out.length > 100000) throw new KError(0, 'output is too long');
      },
      v: function (v, line) { if (v === null) throw new KError(line, 'value is null'); return v; },
      z: function (v, line) { if (v === 0) throw new KError(line, "cannot divided by zero/'0'"); return v; },
      i: function (v, line) {
        v = Math.trunc(v);
        if (!Number.isSafeInteger(v)) throw new KError(line, 'number is too big');
        return v;
      },
      f: function (v) { return v !== null && Number.isInteger(v) ? v.toFixed(1) : v; },
      loop: function (line) { if (++loops > 1000000) throw new KError(line, 'loop is too long'); },
      in: function (type, line) {
        var lines = out.split('\n');
        var s = ask(lines[lines.length - 1] || lines[lines.length - 2] || '');
        if (s === null || s === undefined) throw new KError(line, 'no input');
        out += s + '\n';
        if (type === 'str') return s;
        var x = s.trim();
        if (type === 'bool' && (x === 'true' || x === 'false')) return x === 'true';
        if (type === 'int' && /^-?\d+$/.test(x) && Number.isSafeInteger(Number(x))) return Number(x);
        if (type === 'float' && /^-?\d+(\.\d+)?$/.test(x)) return Number(x);
        throw new KError(line, "'" + s + "' is str not for " + type);
      }
    };
    return $;
  }

  // Jalankan kode K, hasilnya teks output (termasuk error kalau ada)
  function run(src, file, ask) {
    var $ = runtime(ask);
    try {
      new Function('$', translate(src))($);
      return $.text();
    } catch (e) {
      var msg;
      if (e instanceof KError) msg = '<!> error (' + file + (e.line ? ':' + e.line : '') + '): ' + e.msg;
      else if (e instanceof RangeError) msg = '<!> error (' + file + '): function calls are too deep';
      else msg = '<!> error (' + file + '): ' + e.message;
      var out = $.text();
      return (out ? out.replace(/\n?$/, '\n') : '') + msg + '\n1 error while running ^~~';
    }
  }

  return { version: '1.3', translate: translate, run: run };
})();
if (typeof module !== 'undefined') module.exports = KTranspiler;
