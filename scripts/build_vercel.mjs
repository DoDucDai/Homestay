// Build only the assets and HTML that Spring Security permits anonymous visitors to load.
import {createHash} from 'node:crypto';
import {mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync} from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = fileURLToPath(new URL('../', import.meta.url));
const out = path.join(root, 'backend/target/vercel-public');
const publicPages = ['landing', 'explore', 'reserve', 'login', 'assistant', 'support', 'policies'];
const roots = {css: 'frontend/css', js: 'frontend/js', ai: 'ai-rag/web'};
const assets = new Map();
const extensions = new Set(['.css', '.js', '.woff2', '.woff', '.svg', '.webp', '.avif', '.png', '.jpg', '.ico']);

function collect(directory, prefix) {
    for (const name of readdirSync(directory, {withFileTypes: true}).sort((a,b) => a.name.localeCompare(b.name, 'en'))) {
        const relative = prefix + '/' + name.name;
        const file = path.join(directory, name.name);
        if (name.isDirectory()) collect(file, relative);
        else if (name.isFile() && (extensions.has(path.extname(name.name)) || relative === 'css/fonts/OFL.txt')) assets.set(relative, readFileSync(file));
    }
}
for (const [prefix, directory] of Object.entries(roots)) collect(path.join(root, directory), prefix);

const digest = createHash('sha256').update(readFileSync(fileURLToPath(import.meta.url)));
for (const [name, bytes] of assets) digest.update(name).update('\0').update(createHash('sha256').update(bytes).digest());
const assetRoot = '/assets/' + digest.digest('hex').slice(0, 20) + '/';

function write(relative, content) {
    const file = path.join(out, relative);
    mkdirSync(path.dirname(file), {recursive: true});
    writeFileSync(file, content);
}

// Runtime image and script URLs in JS resolve relative to the document, unlike CSS url().
function versionUrls(source) {
    return source.replace(/(["'`])(?:\.\.\/|\/)(css|js|ai)\//g, (_, quote, group) => quote + assetRoot + group + '/');
}

rmSync(out, {recursive: true, force: true});
for (const [name, bytes] of assets) {
    // Render-generated protected pages still refer to these stable paths.
    write(name, bytes);
    write(assetRoot.slice(1) + name, name.endsWith('.js') ? versionUrls(bytes.toString('utf8')) : bytes);
}
for (const page of publicPages) {
    const source = page === 'reserve' ? 'explore' : page;
    const html = readFileSync(path.join(root, 'frontend/pages', source + '.html'), 'utf8');
    write('pages/' + page + '.html', versionUrls(html));
}
console.log('Built ' + publicPages.length + ' public pages and ' + assets.size + ' versioned assets.');
