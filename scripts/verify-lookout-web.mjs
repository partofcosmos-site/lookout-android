#!/usr/bin/env node
/**
 * Lookout Web Studio v3.0.0 — Permanent Node Regression & SW Precache Verification Suite
 * Zero-dependency Node ESM verification script.
 */

import { execFileSync } from 'node:child_process';
import { existsSync, readdirSync, readFileSync, statSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const REPO_ROOT = path.resolve(__dirname, '..');
const DOCS_DIR = path.join(REPO_ROOT, 'docs');

const results = [];

function record(name, passed, details = '') {
  results.push({ name, passed, details });
  const tag = passed ? 'PASS' : 'FAIL';
  console.log(`[${tag}] ${name}${details ? ` — ${details}` : ''}`);
}

function runCheck(name, fn) {
  try {
    const details = fn();
    record(name, true, details || '');
  } catch (err) {
    record(name, false, err instanceof Error ? err.message : String(err));
  }
}

function readDocText(relPath) {
  const fullPath = path.join(DOCS_DIR, relPath);
  if (!existsSync(fullPath)) {
    throw new Error(`Missing file: docs/${relPath}`);
  }
  return readFileSync(fullPath, 'utf8');
}

function extractFunctionSource(source, fnName) {
  const marker = `function ${fnName}(`;
  const start = source.indexOf(marker);
  if (start === -1) {
    throw new Error(`Function "${fnName}" not found in docs/app.js`);
  }
  const openBrace = source.indexOf('{', start);
  if (openBrace === -1) {
    throw new Error(`Opening brace for "${fnName}" not found`);
  }
  let depth = 0;
  let inSingle = false;
  let inDouble = false;
  let inTemplate = false;
  let escaped = false;

  for (let i = openBrace; i < source.length; i++) {
    const ch = source[i];
    if (escaped) {
      escaped = false;
      continue;
    }
    if (ch === '\\' && (inSingle || inDouble || inTemplate)) {
      escaped = true;
      continue;
    }
    if (!inDouble && !inTemplate && ch === "'") {
      inSingle = !inSingle;
      continue;
    }
    if (!inSingle && !inTemplate && ch === '"') {
      inDouble = !inDouble;
      continue;
    }
    if (!inSingle && !inDouble && ch === '`') {
      inTemplate = !inTemplate;
      continue;
    }
    if (inSingle || inDouble || inTemplate) continue;

    if (ch === '{') depth += 1;
    else if (ch === '}') {
      depth -= 1;
      if (depth === 0) {
        return source.slice(start, i + 1);
      }
    }
  }
  throw new Error(`Unbalanced braces while extracting "${fnName}"`);
}

function collectFilesRecursive(dir) {
  const out = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      out.push(...collectFilesRecursive(full));
    } else if (entry.isFile()) {
      out.push(full);
    }
  }
  return out;
}

// 1. node --check syntax on docs/app.js and docs/sw.js
runCheck('1. Syntax check (node --check) on docs/app.js and docs/sw.js', () => {
  const targets = ['app.js', 'sw.js'];
  for (const rel of targets) {
    const full = path.join(DOCS_DIR, rel);
    if (!existsSync(full)) {
      throw new Error(`Missing docs/${rel}`);
    }
    execFileSync(process.execPath, ['--check', full], {
      encoding: 'utf8',
      stdio: ['ignore', 'pipe', 'pipe']
    });
  }
  return 'docs/app.js and docs/sw.js passed node --check';
});

// 2. Every getElementById in docs/app.js exists in docs/index.html
runCheck('2. DOM ID parity (getElementById in docs/app.js vs docs/index.html)', () => {
  const appJs = readDocText('app.js');
  const indexHtml = readDocText('index.html');

  const htmlIds = new Set();
  for (const m of indexHtml.matchAll(/\bid\s*=\s*["']([^"']+)["']/g)) {
    htmlIds.add(m[1]);
  }

  const referencedIds = new Set();
  for (const m of appJs.matchAll(/\bgetElementById\(\s*['"`]([^'"`]+)['"`]\s*\)/g)) {
    referencedIds.add(m[1]);
  }

  if (referencedIds.size === 0) {
    throw new Error('No getElementById calls detected in docs/app.js');
  }

  const missing = [...referencedIds].filter((id) => !htmlIds.has(id));
  if (missing.length > 0) {
    throw new Error(`Missing DOM IDs in docs/index.html: ${missing.join(', ')}`);
  }

  return `${referencedIds.size} referenced IDs verified against ${htmlIds.size} HTML IDs`;
});

// 3. Every relative precache asset in docs/sw.js and every icon in docs/manifest.webmanifest exists on disk
runCheck('3. SW precache assets and manifest icons exist under docs/', () => {
  const swJs = readDocText('sw.js');
  const manifest = JSON.parse(readDocText('manifest.webmanifest'));

  const swArrayNames = ['APP_SHELL', 'STATIC_ICONS'];
  const swAssets = [];
  for (const name of swArrayNames) {
    const re = new RegExp(`const\\s+${name}\\s*=\\s*\\[([\\s\\S]*?)\\]`);
    const match = swJs.match(re);
    if (!match) {
      throw new Error(`Expected array ${name} not found in docs/sw.js`);
    }
    for (const item of match[1].matchAll(/['"]([^'"]+)['"]/g)) {
      swAssets.push(item[1]);
    }
  }

  if (swAssets.length === 0) {
    throw new Error('No precache assets extracted from docs/sw.js');
  }

  const missingAssets = [];
  for (const asset of swAssets) {
    if (!asset.startsWith('./') && !asset.startsWith('/')) continue;
    const normalized = asset === './' || asset === '/' ? 'index.html' : asset.replace(/^\.?\//, '');
    const fullPath = path.join(DOCS_DIR, normalized);
    if (!existsSync(fullPath) || !statSync(fullPath).isFile() || statSync(fullPath).size === 0) {
      missingAssets.push(`sw.js:${asset}`);
    }
  }

  const icons = Array.isArray(manifest.icons) ? manifest.icons : [];
  if (icons.length === 0) {
    throw new Error('manifest.webmanifest has no icons array entries');
  }

  for (const icon of icons) {
    const src = typeof icon?.src === 'string' ? icon.src : '';
    const normalized = src.replace(/^\.?\//, '');
    const fullPath = path.join(DOCS_DIR, normalized);
    if (!src || !existsSync(fullPath) || !statSync(fullPath).isFile() || statSync(fullPath).size === 0) {
      missingAssets.push(`manifest:${src || '<empty>'}`);
    }
  }

  if (missingAssets.length > 0) {
    throw new Error(`Missing or empty assets: ${missingAssets.join(', ')}`);
  }

  return `${swAssets.length} SW precache entries and ${icons.length} manifest icon entries verified on disk`;
});

// 4. manifest.webmanifest valid JSON, theme_color/background_color === #101116, separate any/maskable entries
runCheck('4. Manifest JSON, #101116 theme/background colors, and separate any/maskable icons', () => {
  const manifest = JSON.parse(readDocText('manifest.webmanifest'));

  const expectedColor = '#101116';
  if (String(manifest.theme_color || '').toLowerCase() !== expectedColor) {
    throw new Error(`theme_color is "${manifest.theme_color}", expected "${expectedColor}"`);
  }
  if (String(manifest.background_color || '').toLowerCase() !== expectedColor) {
    throw new Error(`background_color is "${manifest.background_color}", expected "${expectedColor}"`);
  }

  if (!Array.isArray(manifest.icons) || manifest.icons.length === 0) {
    throw new Error('manifest.icons must be a non-empty array');
  }

  let anyCount = 0;
  let maskableCount = 0;
  for (const icon of manifest.icons) {
    const tokens = String(icon.purpose || '').trim().split(/\s+/).filter(Boolean);
    if (tokens.includes('any') && tokens.includes('maskable')) {
      throw new Error(`Icon "${icon.src}" combines "any" and "maskable" in one entry; keep them separate`);
    }
    if (tokens.includes('any')) anyCount += 1;
    if (tokens.includes('maskable')) maskableCount += 1;
  }

  if (anyCount === 0 || maskableCount === 0) {
    throw new Error(`Expected separate any (${anyCount}) and maskable (${maskableCount}) icon entries`);
  }

  return `valid JSON, colors=${expectedColor}, ${anyCount} "any" + ${maskableCount} "maskable" icon entries`;
});

// 5. extractToken rejects plain page URLs and accepts valid Lookout session URLs/tokens
runCheck('5. extractToken unit tests (rejects plain URLs, accepts valid Lookout URLs/tokens)', () => {
  const appJs = readDocText('app.js');
  const fnSource = extractFunctionSource(appJs, 'extractToken');
  const sandbox = {};
  const extractToken = vm.runInNewContext(`(${fnSource})`, sandbox, { timeout: 1000 });

  const rejectCases = [
    '',
    '   ',
    null,
    undefined,
    'https://lookout.hackclub.com/',
    'https://lookout.hackclub.com',
    'https://lapse.hackclub.com/',
    'https://github.com/partofcosmos-site/lookout-android',
    'https://example.com/sessions/short',
    'shorttoken',
    'invalid token with spaces 1234567890'
  ];

  for (const input of rejectCases) {
    const actual = extractToken(input);
    if (actual !== '') {
      throw new Error(`Expected rejection for ${JSON.stringify(input)}, got ${JSON.stringify(actual)}`);
    }
  }

  const acceptCases = [
    ['https://lookout.hackclub.com/record?token=AbCdEf1234567890_xyz', 'AbCdEf1234567890_xyz'],
    ['https://lookout.hackclub.com/sessions/sess_1234567890ABCDEF', 'sess_1234567890ABCDEF'],
    ['lookout://session/deep_1234567890ABCDEF', 'deep_1234567890ABCDEF'],
    ['lookout://record/rec_1234567890ABCDEF', 'rec_1234567890ABCDEF'],
    ['tok_1234567890abcdef', 'tok_1234567890abcdef'],
    ['local-dev1234', 'local-dev1234']
  ];

  for (const [input, expected] of acceptCases) {
    const actual = extractToken(input);
    if (actual !== expected) {
      throw new Error(`Expected ${JSON.stringify(expected)} for ${JSON.stringify(input)}, got ${JSON.stringify(actual)}`);
    }
  }

  return `${rejectCases.length} reject cases + ${acceptCases.length} accept cases passed`;
});

// 6. Zero hardcoded secrets, tokens, or emails in docs/
runCheck('6. Secret, token, and email hygiene scan across docs/', () => {
  const textExts = new Set(['.html', '.js', '.mjs', '.css', '.webmanifest', '.json', '.svg', '.txt', '.md']);
  const files = collectFilesRecursive(DOCS_DIR).filter((f) => textExts.has(path.extname(f).toLowerCase()));

  const rules = [
    { name: 'email-address', re: /\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b/g },
    { name: 'github-token', re: /\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})\b/g },
    { name: 'google-api-key', re: /\bAIza[0-9A-Za-z_-]{35}\b/g },
    { name: 'slack-token', re: /\bxox[baprs]-[0-9A-Za-z-]{10,}\b/g },
    { name: 'aws-access-key', re: /\bAKIA[0-9A-Z]{16}\b/g },
    { name: 'sk-secret-key', re: /\bsk-(?:live-|proj-)?[A-Za-z0-9]{20,}\b/g },
    { name: 'jwt-token', re: /\beyJ[A-Za-z0-9_-]{10,}\.eyJ[A-Za-z0-9_-]{10,}\.[A-Za-z0-9_-]{10,}\b/g },
    { name: 'private-key-block', re: /-----BEGIN [A-Z ]*PRIVATE KEY-----/g },
    { name: 'hardcoded-bearer', re: /Bearer\s+[A-Za-z0-9._-]{16,}/g },
    { name: 'hardcoded-uuid', re: /\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b/gi }
  ];

  const findings = [];
  for (const file of files) {
    const rel = path.relative(REPO_ROOT, file).replace(/\\/g, '/');
    const lines = readFileSync(file, 'utf8').split(/\r?\n/);
    lines.forEach((line, idx) => {
      for (const rule of rules) {
        rule.re.lastIndex = 0;
        if (rule.re.test(line)) {
          // Never print matched secrets or emails; report file, line, and rule only.
          findings.push(`${rel}:${idx + 1} (${rule.name})`);
        }
      }
    });
  }

  if (findings.length > 0) {
    throw new Error(`Sensitive pattern(s) detected: ${findings.join('; ')}`);
  }

  return `${files.length} text files scanned under docs/, 0 findings`;
});

const failed = results.filter((r) => !r.passed);
console.log(`\nSummary: ${results.length - failed.length}/${results.length} checks passed.`);
process.exit(failed.length === 0 ? 0 : 1);
