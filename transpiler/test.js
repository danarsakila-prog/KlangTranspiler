const assert = require('assert');
const K = require('./transpiler.js');
const head = 'using screenio;\nusing variable;\n';
const run = (code, inputs = []) => K.run(head + code, 'main.k', () => inputs.length ? inputs.shift() : null);
const err = (line, msg) => `<!> error (main.k:${line}): ${msg}\n1 error while running ^~~`;

assert.strictEqual(run('# komentar\nfn banner() {\n  textout!("KDroid") nl;\n}\nbanner();'), 'KDroid\n');
assert.strictEqual(run('str u = null;\ntextout!("Name: ");\nichar(u);\ntextout!("Halo " + u) nl;', ['Danar']), 'Name: Danar\nHalo Danar\n');
assert.strictEqual(run('int a = 12;\nif (a < 12) { textout!("x"); } elif (a = 12) { textout!("dua belas"); } else { textout!("y"); }'), 'dua belas');
assert.strictEqual(run('for (int i = 0; i < 3; i++) { textout!(i); }\nint n = 2;\nwhile (n > 0) { n--; textout!(n); }'), '01210');
assert.strictEqual(run('textout!(7 / 2) nl;\ntextout!(7.0 / 7);'), '3\n1.0');
assert.strictEqual(run('textout!("a") nl;\nint b = 1\ntextout!("b");'), err(4, "expected ';' before 'textout!'"));
assert.strictEqual(run('int a = "abc";\ntextout!(umur);'), err(3, "'abc' is str not for int"));
assert.strictEqual(run('textout!(umur);'), err(3, "'umur' vars is not generated"));
assert.strictEqual(run('textout!("a") nl;\ntextout!(1 / 0);\ntextout!("b");'), 'a\n' + err(4, "cannot divided by zero/'0'"));
assert.strictEqual(run('hilang();'), err(3, "'hilang' function is not generated"));
assert.strictEqual(run('while (true) { }'), err(3, 'loop is too long'));
assert.ok(run('fn a() { a(); }\na();').includes('too deep'));
console.log('Semua tes lolos');
