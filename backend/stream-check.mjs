// 验证实际页面的 SSE 处理函数，不依赖网络和固定延时。
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { runInNewContext } from "node:vm";

const html = readFileSync(new URL("src/main/resources/static/index.html", import.meta.url), "utf8");
const script = html.split("<script>")[1].split("</script>")[0];
const functions = script.slice(0, script.indexOf('$("profile").onclick'));

class Element {
  children = [];
  append(child) {
    this.children.push(child);
  }
  setAttribute(key, value) {
    this[key] = value;
  }
  removeAttribute(key) {
    delete this[key];
  }
}

const chat = new Element();
const document = {
  getElementById: (id) => id === "chat" ? chat : new Element(),
  createElement: () => new Element(),
  createTextNode: () => ({
    text: "",
    get length() { return this.text.length; },
    appendData(chunk) { this.text += chunk; },
  }),
};

let controller;
const body = new ReadableStream({start(stream) { controller = stream; }});
const send = runInNewContext(functions + "\nsend", {
  document, TextDecoderStream, fetch: async () => ({ok: true, body}),
});
const sending = send("明天帮我订网球");
const pending = chat.children[1];
const node = pending.children[0];
const encoder = new TextEncoder();
const emit = async (event) => {
  const bytes = encoder.encode("data: " + JSON.stringify(event) + "\r\n\r\n");
  // 逐字节分割，覆盖中文字符与 SSE 帧边界不重合的情况。
  for (const byte of bytes) controller.enqueue(Uint8Array.of(byte));
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(chat.children[1], pending);
  assert.equal(pending.children[0], node);
};
await emit({delta: "已找到"});
assert.equal(node.text,"已找到");
await emit({delta: "场次。"});
assert.equal(node.text,"已找到场次。");
await emit({text:"已找到场次。",source:"场馆服务",card:{c:1,h:15,day:"2030-01-01",action:"BOOK"}});
controller.close();
await sending;
assert.equal(chat.children.length, 2);
assert.equal(chat.children[1], pending);
assert.equal(pending.children[0], node);
assert.equal(node.text,"已找到场次。");
assert.equal(pending.children[1].textContent, "场馆服务");
assert.match(pending.children[2].textContent, /网球场/);
assert.equal(pending["aria-busy"], undefined);
console.log("PASS: same bubble and text node throughout SSE, no duplicate text, source and card appended");

// 后端断流时应换行显示错误，避免界面出现字面量反斜杠。
const incomplete = new ReadableStream({
  start(stream) {
    stream.enqueue(encoder.encode('data: {"delta":"已收到片段"}\n\n'));
    stream.close();
  },
});
const sendPartial = runInNewContext(functions + "\nsend", {
  document, TextDecoderStream, fetch: async () => ({ ok: true, body: incomplete }),
});
await sendPartial("断流测试");
assert.equal(chat.children.at(-1).children[0].text, "已收到片段\n未收到完整答复，请重试");
console.log("PASS: actual newline after interrupted SSE");
