const assert = require('assert');
const path = require('path');
const {
    DEFAULT_WIDTH,
    DEFAULT_HEIGHT,
    MIN_DIM,
    MAX_DIM,
    clampDimension,
    parseSnapPath,
    resolveCacheLocation,
} = require('../src/security');

// 1. Dimension clamping
assert.strictEqual(clampDimension(null, DEFAULT_WIDTH), 800);
assert.strictEqual(clampDimension('', DEFAULT_HEIGHT), 450);
assert.strictEqual(clampDimension('abc', DEFAULT_WIDTH), 800);
assert.strictEqual(clampDimension('-50', DEFAULT_WIDTH), 800);
assert.strictEqual(clampDimension('10', DEFAULT_WIDTH), MIN_DIM);
assert.strictEqual(clampDimension('640', DEFAULT_HEIGHT), 640);
assert.strictEqual(clampDimension('99999', DEFAULT_WIDTH), MAX_DIM);

// 2. Valid 3-segment paths (with and without .png, with URL-encoded umlauts/spaces)
const valid1 = parseSnapPath('/snappy/Mathematik/Differentialrechnung/Differenzierbarkeit.png');
assert.strictEqual(valid1.ok, true);
assert.deepStrictEqual(valid1.parts, ['Mathematik', 'Differentialrechnung', 'Differenzierbarkeit']);
assert.strictEqual(valid1.canonicalPath, 'Mathematik/Differentialrechnung/Differenzierbarkeit');

const valid2 = parseSnapPath('/snappy/Mathematik/Quadratische%20Funktionen/Gr%C3%B6%C3%9Fen');
assert.strictEqual(valid2.ok, true);
assert.deepStrictEqual(valid2.parts, ['Mathematik', 'Quadratische Funktionen', 'Größen']);
assert.strictEqual(valid2.canonicalPath, 'Mathematik/Quadratische%20Funktionen/Gr%C3%B6%C3%9Fen');

const valid3 = parseSnapPath('/snappy/Physik/Kinematik/km%2Fh.png');
assert.strictEqual(valid3.ok, true);
assert.deepStrictEqual(valid3.parts, ['Physik', 'Kinematik', 'km/h']);
assert.strictEqual(valid3.canonicalPath, 'Physik/Kinematik/km%2Fh');

// 3. Path traversal & malformed URL rejection
assert.strictEqual(parseSnapPath('/other/Mathematik/A/B.png').ok, false);
assert.strictEqual(parseSnapPath('/snappy/Mathematik/A').ok, false);
assert.strictEqual(parseSnapPath('/snappy/Mathematik/A/B/C').ok, false);
assert.strictEqual(parseSnapPath('/snappy/Mathematik/../etc/passwd').ok, false);
assert.strictEqual(parseSnapPath('/snappy/Mathematik/%2e%2e/Geheim.png').status, 400);
assert.strictEqual(parseSnapPath('/snappy/Mathematik/%2e/Geheim.png').status, 400);
assert.strictEqual(parseSnapPath('/snappy/Mathematik/A%00B/Topic.png').status, 400);
assert.strictEqual(parseSnapPath('/snappy/Mathematik/%E0%A4%A/Topic.png').status, 400);

// 4. Cache path resolution preserves existing encoded layout (including legacy modified=0) and blocks escapes
const loc = resolveCacheLocation('/opt/snappy/snaps/', 800, 450, valid2.encodedParts, 1730000000000);
assert.strictEqual(loc.directory, path.resolve('/opt/snappy/snaps/800x450/Mathematik/Quadratische%20Funktionen/Gr%C3%B6%C3%9Fen'));
assert.strictEqual(loc.file, path.resolve('/opt/snappy/snaps/800x450/Mathematik/Quadratische%20Funktionen/Gr%C3%B6%C3%9Fen/1730000000000.png'));

const legacyLoc = resolveCacheLocation('/opt/snappy/snaps/', 800, 450, valid3.encodedParts, 0);
assert.strictEqual(legacyLoc.file, path.resolve('/opt/snappy/snaps/800x450/Physik/Kinematik/km%2Fh/0.png'));

assert.throws(() => resolveCacheLocation('/opt/snappy/snaps/', 800, 450, ['..', 'a', 'b'], 123));
assert.throws(() => resolveCacheLocation('/opt/snappy/snaps/', 800, 450, ['a/b', 'a', 'b'], 123));
assert.throws(() => resolveCacheLocation('/opt/snappy/snaps/', 800, 450, ['a', 'b', 'c'], -1));
assert.throws(() => resolveCacheLocation('/opt/snappy/snaps/', 800, 450, ['a', 'b', 'c'], '../evil'));

console.log('Snappy security tests passed!');
