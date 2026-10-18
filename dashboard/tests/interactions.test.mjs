import {build} from 'esbuild';
import {mkdir,rm} from 'node:fs/promises';
const target=new URL('../node_modules/.cache/interaction-tests.mjs',import.meta.url);
await mkdir(new URL('.',target),{recursive:true});
await build({entryPoints:[new URL('./interaction-cases.tsx',import.meta.url).pathname],outfile:target.pathname,bundle:true,platform:'node',format:'esm',packages:'external',jsx:'automatic'});
try{await import(target.href);}finally{await rm(target,{force:true});}
