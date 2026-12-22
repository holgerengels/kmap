const nodePath = require('path');

const DEFAULT_WIDTH = 800;
const DEFAULT_HEIGHT = 450;
const MIN_DIM = 64;
const MAX_DIM = 1920;

function clampDimension(raw, fallback) {
    if (raw === null || raw === undefined || raw === '') {
        return fallback;
    }
    const parsed = Number.parseInt(raw, 10);
    if (!Number.isFinite(parsed) || parsed <= 0) {
        return fallback;
    }
    return Math.min(MAX_DIM, Math.max(MIN_DIM, parsed));
}

function isSafeLogicalSegment(segment) {
    if (typeof segment !== 'string' || segment.length === 0 || segment.length > 255) {
        return false;
    }
    if (segment === '.' || segment === '..') {
        return false;
    }
    return !segment.includes('\0');
}

function isSafeFilesystemSegment(segment) {
    return isSafeLogicalSegment(segment) && !segment.includes('/') && !segment.includes('\\');
}

/**
 * Parses and validates a /snappy/<subject>/<chapter>/<topic>[.png] pathname.
 * Returns { ok: true, parts, encodedParts, canonicalPath } or { ok: false, status, message }.
 */
function parseSnapPath(pathname) {
    if (typeof pathname !== 'string' || !pathname.startsWith('/snappy/')) {
        return { ok: false, status: 404, message: 'Not Found' };
    }
    let rel = pathname.slice('/snappy/'.length);
    if (rel.endsWith('.png')) {
        rel = rel.slice(0, -4);
    }
    const rawParts = rel.split('/');
    if (rawParts.length !== 3) {
        return { ok: false, status: 404, message: 'Not Found' };
    }
    const parts = [];
    for (const rawPart of rawParts) {
        if (!rawPart) {
            return { ok: false, status: 404, message: 'Not Found' };
        }
        let decoded;
        try {
            decoded = decodeURIComponent(rawPart);
        } catch {
            return { ok: false, status: 400, message: 'Bad Request' };
        }
        if (!isSafeLogicalSegment(decoded)) {
            return { ok: false, status: 400, message: 'Bad Request' };
        }
        parts.push(decoded);
    }
    const encodedParts = parts.map(encodeURIComponent);
    if (!encodedParts.every(isSafeFilesystemSegment)) {
        return { ok: false, status: 400, message: 'Bad Request' };
    }
    return {
        ok: true,
        parts,
        encodedParts,
        canonicalPath: encodedParts.join('/'),
    };
}

/**
 * Resolves the snapshot cache directory and PNG file path strictly within basePath.
 * Throws an Error if any resolved path escapes basePath.
 */
function resolveCacheLocation(basePath, width, height, encodedParts, lastModified) {
    const baseRoot = nodePath.resolve(basePath);
    if (!Array.isArray(encodedParts) || encodedParts.length !== 3 || !encodedParts.every(isSafeFilesystemSegment)) {
        throw new Error('Invalid encoded path segments');
    }
    const modToken = String(lastModified);
    if (!/^[0-9]+$/.test(modToken)) {
        throw new Error('Invalid modification timestamp');
    }
    const directory = nodePath.resolve(baseRoot, `${width}x${height}`, ...encodedParts);
    if (!directory.startsWith(baseRoot + nodePath.sep)) {
        throw new Error('Resolved directory escapes cache root');
    }
    const file = nodePath.resolve(directory, `${modToken}.png`);
    if (!file.startsWith(directory + nodePath.sep)) {
        throw new Error('Resolved file escapes snapshot directory');
    }
    return { directory, file };
}

module.exports = {
    DEFAULT_WIDTH,
    DEFAULT_HEIGHT,
    MIN_DIM,
    MAX_DIM,
    clampDimension,
    isSafeLogicalSegment,
    isSafeFilesystemSegment,
    parseSnapPath,
    resolveCacheLocation,
};
