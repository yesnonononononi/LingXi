import test from 'node:test';
import assert from 'node:assert/strict';
import { isAllowed, parseCommand } from '../src/access.mjs';

const access = { allowUsers: [1001], allowGroups: [9001] };

const privateMsg = (userId) => ({ messageType: 'private', userId, groupId: null, atSelf: false });
const groupMsg = (userId, groupId, atSelf) => ({ messageType: 'group', userId, groupId, atSelf });

test('私聊：白名单内放行，名单外拒绝', () => {
  assert.equal(isAllowed(privateMsg(1001), access), true);
  assert.equal(isAllowed(privateMsg(1002), access), false);
});

test('群聊：必须同时在白名单群且 @ 了机器人', () => {
  assert.equal(isAllowed(groupMsg(1001, 9001, true), access), true);
  assert.equal(isAllowed(groupMsg(1001, 9001, false), access), false, '没 @ 不响应');
  assert.equal(isAllowed(groupMsg(1001, 9002, true), access), false, '非白名单群');
  assert.equal(isAllowed(groupMsg(1002, 9001, true), access), false, '群里也要是白名单 QQ');
});

test('命令解析：带参不带参都认，普通文本返回 null', () => {
  assert.deepEqual(parseCommand('/where'), { name: 'where', rest: '' });
  assert.deepEqual(parseCommand('  /stop  '), { name: 'stop', rest: '' });
  assert.deepEqual(parseCommand('/ans A1 2'), { name: 'ans', rest: 'A1 2' });
  assert.equal(parseCommand('帮我看看日志'), null);
  assert.equal(parseCommand('/'), null);
});
