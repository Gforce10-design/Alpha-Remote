import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync, readdirSync} from 'node:fs';

const read = path => readFileSync(new URL('../'+path, import.meta.url),'utf8');

test('all desktop password prompts use the installed product name', () => {
  const prompts = read('shared/auth/PasswordPrompt.c');
  assert.match(prompts, /New Alpha Remote password/);
  assert.doesNotMatch(prompts, /CokacRemote/i);
});

test('help and troubleshooting point to the fork, including translated prompts', () => {
  for (const path of ['macos/Sources/AlphaRemote/AITroubleshoot.swift','macos/Sources/AlphaRemote/CLI.swift',
    'macos/Sources/AlphaRemote/UI/MainWindow.swift','windows/host/cli/Cli.cpp','windows/host/cli/CliStatus.cpp',
    'windows/panel/PanelActions.cpp','windows/panel/Panel.cpp','web/overlay.js','web/i18n.js',
    ...readdirSync(new URL('../web/i18n',import.meta.url)).filter(f=>f.endsWith('.json')).map(f=>'web/i18n/'+f)]) {
    assert.doesNotMatch(read(path), /kstost\/cokactail\/blob\/main\/SKILL.md/, path);
  }
});
