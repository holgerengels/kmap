const config = require('./config');
const {
    DEFAULT_WIDTH,
    DEFAULT_HEIGHT,
    clampDimension,
    parseSnapPath,
    resolveCacheLocation,
} = require('./security');

let puppeteer;
try {
    puppeteer = require('puppeteer-core');
} catch {
    puppeteer = require('puppeteer');
}
if (puppeteer && puppeteer.default) {
    puppeteer = puppeteer.default;
}
const http = require("http");
const fs = require("fs").promises;
const { MongoClient } = require('mongodb');

const host = config.host;
const port = config.port;

const mongoUri = process.env.MONGO_URI || config.mongo.uri || "mongodb://localhost:27017";
const mongoDbName = process.env.MONGO_DB || config.mongo.db;
const instance = process.env.INSTANCE || config.instance;

let server;
let browser;
const mongoClient = new MongoClient(mongoUri);
let db;

async function getDb() {
    if (!db) {
        await mongoClient.connect();
        db = mongoClient.db(mongoDbName);
    }
    return db;
}

async function runPrecacheJob() {
    console.log("Snappy background job");

    const width = DEFAULT_WIDTH;
    const height = DEFAULT_HEIGHT;
    const arr = await latest();
    let count = 0;
    for (const entry of arr) {
        const encodedParts = entry[0];
        const lastModified = entry[1];
        if (!Number.isInteger(lastModified) || lastModified <= 0) {
            continue;
        }
        const canonicalPath = encodedParts.join("/");
        const { directory, file } = resolveCacheLocation(config.path, width, height, encodedParts, lastModified);

        if (!(await exists(file))) {
            console.log("Snappy precache " + canonicalPath);
            await generateSerialized(directory, canonicalPath, file, width, height);

            count++;
            if (count >= 10)
                break;
        }
    }
}

let precacheTimer;
let shuttingDown = false;
function scheduleNextPrecache() {
    if (shuttingDown) return;
    const now = new Date();
    const slots = [12, 21].map(hour => {
        const candidate = new Date(now);
        candidate.setHours(hour, 22, 0, 0);
        if (candidate.getTime() <= now.getTime() + 1000) {
            candidate.setDate(candidate.getDate() + 1);
        }
        return candidate;
    });
    const nextRun = slots.reduce((a, b) => (a < b ? a : b));
    const delayMs = Math.max(1000, nextRun.getTime() - now.getTime());
    precacheTimer = setTimeout(async () => {
        try {
            await runPrecacheJob();
        } catch (err) {
            console.log(err);
        } finally {
            if (!shuttingDown) {
                scheduleNextPrecache();
            }
        }
    }, delayMs);
    if (typeof precacheTimer.unref === 'function') {
        precacheTimer.unref();
    }
}
scheduleNextPrecache();

function determineWidth(url) {
    return clampDimension(url.searchParams.get("width"), DEFAULT_WIDTH);
}

function determineHeight(url) {
    return clampDimension(url.searchParams.get("height"), DEFAULT_HEIGHT);
}

const MAX_CONCURRENT_RENDERS = 3;
let activeRenders = 0;
const renderQueue = [];
const inFlightFiles = new Map();

function acquireRenderSlot() {
    if (activeRenders < MAX_CONCURRENT_RENDERS) {
        activeRenders++;
        return Promise.resolve();
    }
    return new Promise(resolve => renderQueue.push(resolve));
}

function releaseRenderSlot() {
    const next = renderQueue.shift();
    if (next) {
        next();
    } else {
        activeRenders--;
    }
}

async function generateSerialized(directory, canonicalPath, file, width, height) {
    const existing = inFlightFiles.get(file);
    if (existing) {
        return existing;
    }
    const promise = (async () => {
        await acquireRenderSlot();
        try {
            if (!(await exists(file))) {
                await generate(directory, canonicalPath, file, width, height);
            }
        } finally {
            releaseRenderSlot();
        }
    })();
    inFlightFiles.set(file, promise);
    try {
        await promise;
    } finally {
        inFlightFiles.delete(file);
    }
}

(async () => {
    const launchOptions = { args: ['--disable-dev-shm-usage', '--no-sandbox'] };
    if (process.env.PUPPETEER_EXECUTABLE_PATH) {
        launchOptions.executablePath = process.env.PUPPETEER_EXECUTABLE_PATH;
    }
    browser = await puppeteer.launch(launchOptions);

    const requestListener = async function (req, res) {
        try {
            let url = new URL(req.url, "https://kmap.eu");
            let path = url.pathname;

            if (path === "/health" || path === "/snappy/health") {
                res.statusCode = 200;
                res.setHeader("Content-Type", "application/json");
                res.end('{"status":"ok"}');
                return;
            }

            let width = determineWidth(url);
            let height = determineHeight(url);

            const parsed = parseSnapPath(path);
            if (!parsed.ok) {
                res.statusCode = parsed.status;
                res.setHeader('Content-Type', 'text/plain; charset=utf-8');
                res.end(parsed.message);
                return;
            }

            const { parts, encodedParts, canonicalPath } = parsed;
            console.log("Snappy snap " + canonicalPath);

            const lastModified = await modified(parts);
            if (lastModified === null) {
                res.statusCode = 404;
                res.setHeader('Content-Type', 'text/plain; charset=utf-8');
                res.end('Not Found');
                return;
            }

            const { directory, file } = resolveCacheLocation(config.path, width, height, encodedParts, lastModified);

            const cached = await exists(file);
            if (!cached) {
                console.log("Snappy regenerate " + canonicalPath);
                await generateSerialized(directory, canonicalPath, file, width, height);
            }
            else {
                console.log("Snappy load from cache " + canonicalPath);
            }
            let fileName = parts[2];
            await sendFile(res, file, fileName);
        }
        catch (err) {
            console.error(err);
            res.statusCode = 500;
            res.setHeader('Content-Type', 'text/plain; charset=utf-8');
            res.end('Internal Server Error');
        }
    };

    server = http.createServer(requestListener);
    server.listen(port, host, () => {
        console.log(`Snappy is running on http://${host}:${port}`);
    });

})();

const cleanupServer = async function() {
    console.log('Snappy is going down ..');
    shuttingDown = true;
    if (precacheTimer) clearTimeout(precacheTimer);
    if (server) await server.close();
    if (browser) await browser.close();
    await mongoClient.close();
    console.log("Snappy has stopped ..");
};

async function latest() {
    try {
        const database = await getDb();
        const cursor = database.collection('cards').find(
            { instance, modified: { $exists: true }, chapter: { $exists: true }, topic: { $exists: true } },
            { projection: { subject: 1, chapter: 1, topic: 1, modified: 1 } }
        ).sort({ modified: -1 });

        const map = new Map();
        for await (const doc of cursor) {
            if (!doc.subject || !doc.chapter || !doc.topic || !Number.isInteger(doc.modified) || doc.modified <= 0) {
                continue;
            }
            const encodedParts = [
                encodeURIComponent(doc.subject),
                encodeURIComponent(doc.chapter),
                encodeURIComponent(doc.topic),
            ];
            const key = encodedParts.join("/");
            if (!map.has(key)) {
                map.set(key, [encodedParts, doc.modified]);
            }
        }
        return [...map.values()].sort((a, b) => b[1] - a[1]);
    } catch (err) {
        console.log(err);
        return [];
    }
}

async function modified(parts) {
    try {
        const database = await getDb();
        const doc = await database.collection('cards').findOne(
            { instance, subject: parts[0], chapter: parts[1], topic: parts[2] },
            { projection: { modified: 1 } }
        );
        if (!doc) {
            return null;
        }
        const ts = Number(doc.modified);
        return Number.isFinite(ts) && ts > 0 ? Math.trunc(ts) : 0;
    } catch (err) {
        console.error(err);
        return null;
    }
}

async function exists(path) {
    try {
        await fs.access(path);
        return true;
    } catch {
        return false;
    }
}

const windowSet = (page, name, value) => page.evaluateOnNewDocument(`Object.defineProperty(window, '${name}', { get: function() { return '${value}' } })`);

async function generate(directory, path, file, width, height) {
    await fs.mkdir(directory, {recursive: true});
    const url = "https://kmap.eu/app/browser/" + path;
    const page = await browser.newPage();
    try {
        await page.setViewport({width: width + 16, height: height + 48 + 16});
        await windowSet(page, 'compactCards', true);
        await page.goto(url, {waitUntil: 'networkidle0'});
        await new Promise(r => setTimeout(r, 1000));
        await page.screenshot({path: file, clip: {x: 8, y: 48 + 8, width: width, height: height}});
    } finally {
        await page.close();
    }
}

async function sendFile(res, location, fileName) {
    const content = await fs.readFile(location);
    res.setHeader("Content-Type", "image/png");
    res.setHeader("X-Content-Type-Options", "nosniff");
    res.setHeader("Content-Disposition", "attachment; filename=\"" + encodeURIComponent(fileName) + ".png\"");
    res.writeHead(200);
    res.end(content);
}

const signals = ["SIGINT", "SIGTERM"];
signals.forEach((signal) => process.on(signal, cleanupServer.bind(this, signal)));
