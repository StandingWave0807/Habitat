'use strict';
// The isolated Python fixture owns the only local app-server. This driver speaks stdio only.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const { EventEmitter } = require('node:events');
const { Client } = require('../vscode/codex');
const c = require('../vscode/core');
assert.ok(fs.existsSync('fixture.only') && process.env.CODEX_HOME.endsWith('empty-profile'));
const token = { isCancellationRequested:false, onCancellationRequested(){return {dispose(){}};} };
const client = new Client({
    readId:()=>process.argv[2],saveId:()=>assert.fail('unexpected new thread'),roots:[],
    find:async()=>'loopback',
    launch:()=>Object.assign(new EventEmitter(),{stdin:process.stdout, stdout:process.stdin, exitCode:0})
});
(async()=>{
    try {
        const sources=[{path:'Sample.java', start:1, rows:['int n = 1;']}];
        const notes=await client.ask({sources,lang:'zh'},token);
        assert.equal(c.parse(notes,sources,'zh').notes.length,1);
        const revision=await client.ask({sources,lang:'zh',instruction:'REVISION_INPUT_SENTINEL'},token);
        assert.equal(revision.replacement,'int n = 2;');
        assert.equal(c.parse({notes:revision.notes},[{...sources[0],rows:[revision.replacement]}],'zh').notes.length,1);
    } finally { await client.close(); process.stdin.destroy(); }
})().catch(error=>{console.error(error);process.exitCode=1;});
