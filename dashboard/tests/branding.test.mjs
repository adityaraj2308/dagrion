import {test} from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync,readdirSync} from 'node:fs';
test('brand and browser share the transparent canonical vector symbol',()=>{
 const assets=readdirSync(new URL('../public/',import.meta.url)).filter(name=>name.endsWith('.svg'));
 assert.equal(assets.length,1);const asset=assets[0];assert.match(asset,/^dagrion-mark-[a-f0-9]{12}\.svg$/);
 const svg=readFileSync(new URL('../public/'+asset,import.meta.url),'utf8');
 const brand=readFileSync(new URL('../src/components/Feedback.tsx',import.meta.url),'utf8');
 const html=readFileSync(new URL('../index.html',import.meta.url),'utf8');
 assert.ok(brand.includes('src="/'+asset+'"'));assert.ok(html.includes('href="/'+asset+'"'));assert.ok(!html.includes('/favicon.svg'));assert.ok(!brand.includes('/favicon.svg'));
 assert.match(svg,/<path /);assert.match(svg,/#9FA8FF/i);assert.doesNotMatch(svg,/<(rect|image|filter|linearGradient|radialGradient)\b|data:image/);
});
