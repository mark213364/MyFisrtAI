import test from "node:test";
import assert from "node:assert/strict";
import { detectBotMention, PlayerChatContext } from "./chat-context.js";

test("detects nickname at start and case-insensitively", () => {
  assert.equal(detectBotMention("myfisrtai привет", "MyFisrtAI").mentioned, true);
});
test("detects nickname after a greeting as direct address", () => {
  const result = detectBotMention("эй MyFisrtAI, пойдём со мной", "MyFisrtAI");
  assert.equal(result.mentioned, true);
  assert.equal(result.addressed, true);
  assert.match(result.text, /пойдём со мной/);
});
test("does not match a longer nickname token", () => {
  assert.equal(detectBotMention("MyFisrtAI2 привет", "MyFisrtAI").mentioned, false);
});
test("keeps a short per-player chat context", () => {
  const context = new PlayerChatContext(2);
  context.add("Alex", "one");
  context.add("Alex", "two");
  context.add("Alex", "three");
  assert.deepEqual(context.recent("alex").map(x => x.message), ["two", "three"]);
});
