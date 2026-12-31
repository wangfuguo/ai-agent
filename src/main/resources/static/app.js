/* ============ 运单核验控制台 · SSE 流式消费 ============ */
"use strict";

const $ = (id) => document.getElementById(id);

const SAMPLE_COMPANY = {
  waybillNo: "C001", shipperName: "华为技术有限公司", shipperPhone: "13800000000",
  shipperAddress: "广东省深圳市龙岗区坂田街道", consigneeName: "顺丰速运有限公司",
  consigneePhone: "13900000000", consigneeAddress: "上海市浦东新区张江高科技园区",
  cargoName: "聚乙烯颗粒", weightKg: 1000, quantity: 50, shipDate: "2026-12-01"
};
const SAMPLE_CUSTOMER = {
  waybillNo: "K999", shipperName: "华为技术", shipperPhone: "+86 138-0000-0000",
  shipperAddress: "深圳龙岗坂田", consigneeName: "顺丰速运",
  consigneePhone: "13900000000", consigneeAddress: "上海浦东张江高科园区",
  cargoName: "PE粒子", weightKg: 1005, quantity: 50, shipDate: "2026-12-01"
};

let verifyFile = null;
let extractFile = null;
let streaming = false;

/* ---------- 标签页 ---------- */
document.querySelectorAll(".tab").forEach((tab) => {
  tab.addEventListener("click", () => {
    document.querySelectorAll(".tab").forEach((t) => t.classList.toggle("active", t === tab));
    document.querySelectorAll(".tab-panel").forEach((p) =>
      p.classList.toggle("active", p.id === "tab-" + tab.dataset.tab));
    if (tab.dataset.tab === "receipt") loadSamples();
    if (tab.dataset.tab === "knowledge") { loadKnowledge(); loadLoop(); }
    if (tab.dataset.tab === "enterprise") loadEqaDocs();
    // 对话类 Tab 自带会话区，隐藏公共输出面板
    document.querySelector(".output").hidden = ["chat", "enterprise"].includes(tab.dataset.tab);
  });
});

/* ---------- 时钟 ---------- */
setInterval(() => {
  $("clock").textContent = new Date().toLocaleTimeString("zh-CN", { hour12: false });
}, 1000);

/* ---------- 运单比对 ---------- */
$("fillSampleBtn").addEventListener("click", () => {
  $("companyJson").value = JSON.stringify(SAMPLE_COMPANY, null, 2);
  $("customerJson").value = JSON.stringify(SAMPLE_CUSTOMER, null, 2);
});

$("matchBtn").addEventListener("click", () => {
  let company, customer;
  try {
    company = JSON.parse($("companyJson").value);
    customer = JSON.parse($("customerJson").value);
  } catch (e) {
    showError("JSON 解析失败：" + e.message);
    return;
  }
  runStream("/api/waybill/match/stream", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ companyWaybill: company, customerWaybill: customer })
  }, "waybill");
});

/* ---------- 回单样例管理 ---------- */
async function loadSamples() {
  try {
    const res = await fetch("/api/receipt/samples");
    const data = await res.json();
    const entries = Object.entries(data);
    $("sampleList").innerHTML = entries.length
      ? entries.map(([id, n]) => `<li><span>${escapeHtml(id)}</span><span class="count">${n} / 3 张</span></li>`).join("")
      : '<li class="empty">暂无客户样例，请先上传</li>';
  } catch (e) {
    $("sampleList").innerHTML = `<li class="empty">样例列表加载失败：${escapeHtml(e.message)}</li>`;
  }
}

$("uploadSampleBtn").addEventListener("click", async () => {
  const file = $("sampleFile").files[0];
  const customerId = $("customerId").value.trim();
  if (!file) return showError("请先选择样例图片");
  if (!customerId) return showError("请填写客户 ID");
  const form = new FormData();
  form.append("file", file);
  try {
    const res = await fetch(`/api/receipt/samples/${encodeURIComponent(customerId)}`, { method: "POST", body: form });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || res.status);
    $("sampleFile").value = "";
    loadSamples();
  } catch (e) {
    showError("样例上传失败：" + e.message);
  }
});

/* ---------- 待核验图片：拖拽 / 点击 / 预览 ---------- */
const dropZone = $("dropZone");
dropZone.addEventListener("click", () => $("verifyFile").click());
dropZone.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") $("verifyFile").click(); });
["dragover", "dragenter"].forEach((ev) => dropZone.addEventListener(ev, (e) => {
  e.preventDefault(); dropZone.classList.add("dragover");
}));
["dragleave", "drop"].forEach((ev) => dropZone.addEventListener(ev, (e) => {
  e.preventDefault(); dropZone.classList.remove("dragover");
}));
dropZone.addEventListener("drop", (e) => {
  if (e.dataTransfer.files.length) setVerifyFile(e.dataTransfer.files[0]);
});
$("verifyFile").addEventListener("change", () => {
  if ($("verifyFile").files.length) setVerifyFile($("verifyFile").files[0]);
});

function setVerifyFile(file) {
  verifyFile = file;
  const img = $("preview");
  img.src = URL.createObjectURL(file);
  img.hidden = false;
  dropZone.querySelector(".drop-hint").hidden = true;
}

$("verifyBtn").addEventListener("click", () => {
  const customerId = $("customerId").value.trim();
  if (!customerId) return showError("请填写客户 ID");
  if (!verifyFile) return showError("请先选择待核验图片");
  const form = new FormData();
  form.append("customerId", customerId);
  form.append("image", verifyFile);
  runStream("/api/receipt/verify/stream", { method: "POST", body: form }, "receipt");
});

/* ---------- 回单号识别：拖拽 / 点击 / 预览 ---------- */
const extractDropZone = $("extractDropZone");
extractDropZone.addEventListener("click", () => $("extractFile").click());
extractDropZone.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") $("extractFile").click(); });
["dragover", "dragenter"].forEach((ev) => extractDropZone.addEventListener(ev, (e) => {
  e.preventDefault(); extractDropZone.classList.add("dragover");
}));
["dragleave", "drop"].forEach((ev) => extractDropZone.addEventListener(ev, (e) => {
  e.preventDefault(); extractDropZone.classList.remove("dragover");
}));
extractDropZone.addEventListener("drop", (e) => {
  if (e.dataTransfer.files.length) setExtractFile(e.dataTransfer.files[0]);
});
$("extractFile").addEventListener("change", () => {
  if ($("extractFile").files.length) setExtractFile($("extractFile").files[0]);
});

function setExtractFile(file) {
  extractFile = file;
  const img = $("extractPreview");
  img.src = URL.createObjectURL(file);
  img.hidden = false;
  extractDropZone.querySelector(".drop-hint").hidden = true;
}

$("extractBtn").addEventListener("click", () => {
  const customerId = $("extractCustomerId").value.trim();
  if (!customerId) return showError("请填写客户 ID");
  if (!extractFile) return showError("请先选择待识别图片");
  const form = new FormData();
  form.append("customerId", customerId);
  form.append("image", extractFile);
  runStream("/api/receipt/extract/stream", { method: "POST", body: form }, "extract");
});

/* ---------- 知识库管理 ---------- */
async function loadKnowledge() {
  try {
    const res = await fetch("/api/knowledge");
    const data = await res.json();
    const entries = Object.entries(data);
    $("knowledgeList").innerHTML = entries.length
      ? entries.map(([id, n]) =>
          `<li><span>${escapeHtml(id)}</span><span class="count">${n} 块</span><button class="btn ghost small" data-del="${escapeHtml(id)}">删除</button></li>`).join("")
      : '<li class="empty">暂无规则文档，请先上传</li>';
  } catch (e) {
    $("knowledgeList").innerHTML = `<li class="empty">知识库列表加载失败：${escapeHtml(e.message)}</li>`;
  }
}

$("knowledgeList").addEventListener("click", async (e) => {
  const id = e.target.dataset && e.target.dataset.del;
  if (!id) return;
  try {
    const res = await fetch(`/api/knowledge/${encodeURIComponent(id)}`, { method: "DELETE" });
    if (!res.ok) throw new Error((await res.json()).error || res.status);
    loadKnowledge();
  } catch (err) {
    showError("删除失败：" + err.message);
  }
});

$("knowledgeUploadBtn").addEventListener("click", async () => {
  const file = $("knowledgeFile").files[0];
  const customerId = $("knowledgeCustomerId").value.trim();
  if (!file) return showError("请先选择 txt/md 规则文档");
  if (!customerId) return showError("请填写客户 ID");
  const form = new FormData();
  form.append("file", file);
  $("knowledgeStatus").textContent = "入库中…";
  try {
    const res = await fetch(`/api/knowledge/${encodeURIComponent(customerId)}`, { method: "POST", body: form });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || res.status);
    $("knowledgeFile").value = "";
    $("knowledgeStatus").textContent = `✓ ${customerId} 入库成功，共 ${data.chunks} 个文档块`;
    loadKnowledge();
  } catch (e) {
    $("knowledgeStatus").textContent = "";
    showError("规则文档入库失败：" + e.message);
  }
});

/* ---------- 知识闭环：观察记录 → 草稿编译 → 人工审核 ---------- */
async function loadLoop() {
  const customerId = $("loopCustomerId").value.trim();
  if (!customerId) return;
  const base = `/api/knowledge/${encodeURIComponent(customerId)}`;
  try {
    const [obsRes, draftRes] = await Promise.all([fetch(base + "/observations"), fetch(base + "/drafts")]);
    const observations = await obsRes.json();
    const drafts = await draftRes.json();
    $("observationList").innerHTML = observations.length
      ? observations.map((o) => `<li class="observation">${escapeHtml(o)}</li>`).join("")
      : '<li class="empty">暂无观察记录，先去核验一张回单</li>';
    $("draftList").innerHTML = drafts.length
      ? drafts.map((d) => `
        <div class="draft-item">
          <div class="draft-head">
            <span class="draft-id mono">${escapeHtml(d.draftId)}</span>
            <span class="draft-target mono">${d.targetRuleId ? "更新 " + escapeHtml(d.targetRuleId) : "新增规则"}</span>
            <span class="draft-title">${escapeHtml(d.title)}</span>
          </div>
          <p class="draft-content">${escapeHtml(d.content)}</p>
          <div class="draft-actions">
            <button class="btn ghost small" data-approve="${escapeHtml(d.draftId)}">✓ 批准入库</button>
            <button class="btn ghost small" data-reject="${escapeHtml(d.draftId)}">✗ 驳回</button>
          </div>
        </div>`).join("")
      : '<p class="empty-note">暂无待审草稿</p>';
  } catch (e) {
    $("loopStatus").textContent = "闭环面板加载失败：" + e.message;
  }
}

$("loopRefreshBtn").addEventListener("click", () => { $("loopStatus").textContent = ""; loadLoop(); });
$("loopCustomerId").addEventListener("change", loadLoop);

$("compileDraftsBtn").addEventListener("click", async () => {
  const customerId = $("loopCustomerId").value.trim();
  if (!customerId) return showError("请填写客户 ID");
  $("loopStatus").textContent = "编译中…";
  try {
    const res = await fetch(`/api/knowledge/${encodeURIComponent(customerId)}/drafts/compile`, { method: "POST" });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || res.status);
    $("loopStatus").textContent = data.length
      ? `✓ 生成 ${data.length} 条草稿，请审核`
      : "没有可编译的观察记录（先去核验一张回单）";
    loadLoop();
  } catch (e) {
    $("loopStatus").textContent = "";
    showError("草稿编译失败：" + e.message);
  }
});

$("draftList").addEventListener("click", async (e) => {
  const approve = e.target.dataset && e.target.dataset.approve;
  const reject = e.target.dataset && e.target.dataset.reject;
  if (!approve && !reject) return;
  const customerId = $("loopCustomerId").value.trim();
  const draftId = approve || reject;
  const action = approve ? "approve" : "reject";
  try {
    const res = await fetch(`/api/knowledge/${encodeURIComponent(customerId)}/drafts/${encodeURIComponent(draftId)}/${action}`,
      { method: "POST" });
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || res.status);
    $("loopStatus").textContent = approve
      ? `✓ ${draftId} 已入库：规则页 v${data.version}，索引重建 ${data.chunks} 块`
      : `✓ ${draftId} 已驳回`;
    loadLoop();
    loadKnowledge();
  } catch (err) {
    showError("审核操作失败：" + err.message);
  }
});

/* ---------- 智能对话（路由 Agent，SSE：delta/tool/result/error） ---------- */
let chatImage = null;

$("chatAttachBtn").addEventListener("click", () => $("chatFile").click());
$("chatFile").addEventListener("change", () => {
  chatImage = $("chatFile").files[0] || null;
  $("chatAttachName").textContent = chatImage ? "📎 " + chatImage.name : "";
});

$("chatSendBtn").addEventListener("click", sendChat);
$("chatInput").addEventListener("keydown", (e) => { if (e.key === "Enter") sendChat(); });

async function sendChat() {
  if (streaming) return;
  const message = $("chatInput").value.trim();
  if (!message) return;
  const customerId = $("chatCustomerId").value.trim();
  const form = new FormData();
  form.append("message", message);
  if (customerId) form.append("customerId", customerId);
  if (chatImage) form.append("image", chatImage);

  appendChatMsg("user", message + (chatImage ? "（附图 " + chatImage.name + "）" : ""));
  $("chatInput").value = "";
  $("chatFile").value = "";
  chatImage = null;
  $("chatAttachName").textContent = "";

  const agentBubble = appendChatMsg("agent", "");
  agentBubble.classList.add("streaming");
  const toolRow = document.createElement("div");
  toolRow.className = "chat-tools";
  agentBubble.parentElement.insertBefore(toolRow, agentBubble);

  streaming = true;
  setButtonsDisabled(true);
  setChatStatus("streaming", "调度中");
  try {
    const res = await fetch("/api/agent/chat", { method: "POST", body: form });
    if (!res.ok) {
      let msg = "HTTP " + res.status;
      try { msg = (await res.json()).error || msg; } catch (_) { /* 忽略 */ }
      throw new Error(msg);
    }
    const reader = res.body.getReader();
    const decoder = new TextDecoder("utf-8");
    let buffer = "";
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      let sep;
      while ((sep = buffer.indexOf("\n\n")) >= 0) {
        const block = buffer.slice(0, sep);
        buffer = buffer.slice(sep + 2);
        const { event, data } = parseSseBlock(block);
        if (event === "delta") {
          agentBubble.textContent += data;
          scrollChat();
        } else if (event === "tool") {
          const chip = document.createElement("span");
          chip.className = "tool-chip";
          chip.textContent = "⚙ " + data;
          toolRow.appendChild(chip);
          scrollChat();
        } else if (event === "result") {
          try {
            const answer = JSON.parse(data).answer;
            if (answer) agentBubble.textContent = answer;
          } catch (_) { /* 保留流式文本 */ }
        } else if (event === "error") {
          throw new Error(data);
        }
      }
    }
    if (!agentBubble.textContent) agentBubble.textContent = "（无回答）";
    setChatStatus("done", "完成");
  } catch (e) {
    setChatStatus("error", "失败");
    if (!agentBubble.textContent) agentBubble.remove();
    appendChatMsg("error", "⚠ " + e.message);
  } finally {
    agentBubble.classList.remove("streaming");
    if (!toolRow.children.length) toolRow.remove();
    streaming = false;
    setButtonsDisabled(false);
    scrollChat();
  }
}

function appendChatMsg(role, text) {
  const wrap = document.createElement("div");
  wrap.className = "chat-msg " + role;
  const bubble = document.createElement("div");
  bubble.className = "chat-bubble";
  bubble.textContent = text;
  wrap.appendChild(bubble);
  $("chatLog").appendChild(wrap);
  scrollChat();
  return bubble;
}

function scrollChat() {
  const log = $("chatLog");
  log.scrollTop = log.scrollHeight;
}

function setChatStatus(cls, text) {
  const el = $("chatStatus");
  el.className = "status " + cls;
  el.textContent = text;
}

/* ---------- 企业知识问答（独立 RAG，SSE：sources/delta/result/error） ---------- */
let eqaConversationId = crypto.randomUUID();

async function loadEqaDocs() {
  try {
    const res = await fetch("/api/enterprise-knowledge/documents");
    const docs = await res.json();
    $("eqaDocList").innerHTML = docs.length
      ? docs.map((d) => `
          <li>
            <span class="eqa-doc-title">${escapeHtml(d.title)}</span>
            <span class="count">${escapeHtml(d.sourceType)} · ${d.chunks} 块</span>
            <button class="btn ghost small" data-eqa-del="${escapeHtml(d.docId)}">删除</button>
          </li>`).join("")
      : '<li class="empty">暂无企业知识，请先入库</li>';
  } catch (e) {
    $("eqaDocList").innerHTML = `<li class="empty">文档列表加载失败：${escapeHtml(e.message)}</li>`;
  }
}

$("eqaDocList").addEventListener("click", async (e) => {
  const id = e.target.dataset && e.target.dataset.eqaDel;
  if (!id) return;
  try {
    const res = await fetch(`/api/enterprise-knowledge/documents/${encodeURIComponent(id)}`, { method: "DELETE" });
    if (!res.ok) throw new Error((await res.json()).error || res.status);
    loadEqaDocs();
  } catch (err) {
    $("eqaIngestStatus").textContent = "⚠ 删除失败：" + err.message;
  }
});

async function eqaIngest(request, successText) {
  $("eqaIngestStatus").textContent = "入库中…";
  try {
    const res = await fetch("/api/enterprise-knowledge/" + request.path, request.options);
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || res.status);
    $("eqaIngestStatus").textContent = `✓ ${successText(data)}，共 ${data.chunks} 个知识块`;
    loadEqaDocs();
    return true;
  } catch (e) {
    $("eqaIngestStatus").textContent = "⚠ 入库失败：" + e.message;
    return false;
  }
}

$("eqaUploadBtn").addEventListener("click", async () => {
  const file = $("eqaFile").files[0];
  if (!file) return void ($("eqaIngestStatus").textContent = "⚠ 请先选择文档文件");
  const form = new FormData();
  form.append("file", file);
  if (await eqaIngest({ path: "documents", options: { method: "POST", body: form } }, (d) => d.title)) {
    $("eqaFile").value = "";
  }
});

$("eqaUrlBtn").addEventListener("click", async () => {
  const url = $("eqaUrl").value.trim();
  if (!url) return void ($("eqaIngestStatus").textContent = "⚠ 请填写网页地址");
  const body = JSON.stringify({ url, title: $("eqaUrlTitle").value.trim() });
  const options = { method: "POST", headers: { "Content-Type": "application/json" }, body };
  if (await eqaIngest({ path: "urls", options }, (d) => d.title)) {
    $("eqaUrl").value = "";
    $("eqaUrlTitle").value = "";
  }
});

$("eqaEntryBtn").addEventListener("click", async () => {
  const title = $("eqaEntryTitle").value.trim();
  const content = $("eqaEntryContent").value.trim();
  if (!title || !content) return void ($("eqaIngestStatus").textContent = "⚠ 条目标题与正文不能为空");
  const options = {
    method: "POST", headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ title, content })
  };
  if (await eqaIngest({ path: "entries", options }, (d) => d.title)) {
    $("eqaEntryTitle").value = "";
    $("eqaEntryContent").value = "";
  }
});

$("eqaSendBtn").addEventListener("click", sendEqa);
$("eqaInput").addEventListener("keydown", (e) => { if (e.key === "Enter") sendEqa(); });
$("eqaNewBtn").addEventListener("click", () => {
  if (streaming) return;
  eqaConversationId = crypto.randomUUID();
  $("eqaLog").innerHTML = '<div class="chat-msg agent"><div class="chat-bubble">已开启新会话，历史上下文已清空。请提问。</div></div>';
  setEqaStatus("idle", "待命");
});

async function sendEqa() {
  if (streaming) return;
  const message = $("eqaInput").value.trim();
  if (!message) return;
  const form = new FormData();
  form.append("message", message);
  form.append("conversationId", eqaConversationId);

  appendEqaMsg("user", message);
  $("eqaInput").value = "";
  const agentBubble = appendEqaMsg("agent", "");
  agentBubble.classList.add("streaming");

  streaming = true;
  setButtonsDisabled(true);
  setEqaStatus("streaming", "检索回答中");
  try {
    const res = await fetch("/api/enterprise-knowledge/chat", { method: "POST", body: form });
    if (!res.ok) {
      let msg = "HTTP " + res.status;
      try { msg = (await res.json()).error || msg; } catch (_) { /* 忽略 */ }
      throw new Error(msg);
    }
    const reader = res.body.getReader();
    const decoder = new TextDecoder("utf-8");
    let buffer = "";
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      let sep;
      while ((sep = buffer.indexOf("\n\n")) >= 0) {
        const block = buffer.slice(0, sep);
        buffer = buffer.slice(sep + 2);
        const { event, data } = parseSseBlock(block);
        if (event === "delta") {
          agentBubble.textContent += data;
          scrollEqa();
        } else if (event === "sources") {
          renderEqaSources(agentBubble.parentElement, data);
        } else if (event === "result") {
          try {
            const answer = JSON.parse(data).answer;
            if (answer) agentBubble.textContent = answer;
          } catch (_) { /* 保留流式文本 */ }
        } else if (event === "error") {
          throw new Error(data);
        }
      }
    }
    if (!agentBubble.textContent) agentBubble.textContent = "（无回答）";
    setEqaStatus("done", "完成");
  } catch (e) {
    setEqaStatus("error", "失败");
    if (!agentBubble.textContent) agentBubble.remove();
    appendEqaMsg("error", "⚠ " + e.message);
  } finally {
    agentBubble.classList.remove("streaming");
    streaming = false;
    setButtonsDisabled(false);
    scrollEqa();
  }
}

// 来源卡片插在回答气泡下方，编号与回答中的 [n] 引用对应，点开可看原文
function renderEqaSources(wrap, data) {
  let sources;
  try { sources = JSON.parse(data); } catch (_) { return; }
  if (!Array.isArray(sources) || !sources.length) return;
  const box = document.createElement("div");
  box.className = "eqa-sources";
  box.innerHTML = sources.map((s) => `
    <details class="eqa-source">
      <summary><span class="eqa-source-no mono">[${s.index}]</span> 《${escapeHtml(s.title)}》
        <span class="eqa-source-tag">${escapeHtml(s.sourceType)}</span></summary>
      <p>${escapeHtml(s.text)}</p>
    </details>`).join("");
  wrap.appendChild(box);
  scrollEqa();
}

function appendEqaMsg(role, text) {
  const wrap = document.createElement("div");
  wrap.className = "chat-msg " + role;
  const bubble = document.createElement("div");
  bubble.className = "chat-bubble";
  bubble.textContent = text;
  wrap.appendChild(bubble);
  $("eqaLog").appendChild(wrap);
  scrollEqa();
  return bubble;
}

function scrollEqa() {
  const log = $("eqaLog");
  log.scrollTop = log.scrollHeight;
}

function setEqaStatus(cls, text) {
  const el = $("eqaStatus");
  el.className = "status " + cls;
  el.textContent = text;
}

/* ---------- SSE 流式消费（POST 无法用 EventSource，手动解析） ---------- */
async function runStream(url, options, kind) {
  if (streaming) return;
  streaming = true;
  setButtonsDisabled(true);
  resetOutput();
  setStatus("streaming", "流式输出中");
  const pre = $("streamText");
  pre.classList.add("streaming");

  try {
    const res = await fetch(url, options);
    if (!res.ok) {
      let message = "HTTP " + res.status;
      try { message = (await res.json()).error || message; } catch (_) { /* 忽略 */ }
      throw new Error(message);
    }
    const reader = res.body.getReader();
    const decoder = new TextDecoder("utf-8");
    let buffer = "";
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      // SSE 事件以空行分隔
      let sep;
      while ((sep = buffer.indexOf("\n\n")) >= 0) {
        const block = buffer.slice(0, sep);
        buffer = buffer.slice(sep + 2);
        handleEvent(parseSseBlock(block), kind, pre);
      }
    }
    setStatus("done", "完成");
  } catch (e) {
    setStatus("error", "失败");
    showError(e.message);
  } finally {
    pre.classList.remove("streaming");
    streaming = false;
    setButtonsDisabled(false);
  }
}

function parseSseBlock(block) {
  let event = "message";
  const dataLines = [];
  for (const line of block.split("\n")) {
    if (line.startsWith("event:")) event = line.slice(6).trim();
    else if (line.startsWith("data:")) dataLines.push(line.slice(5).replace(/^ /, ""));
  }
  return { event, data: dataLines.join("\n") };
}

function handleEvent({ event, data }, kind, pre) {
  if (event === "delta") {
    pre.textContent += data;
    pre.scrollTop = pre.scrollHeight;
  } else if (event === "result") {
    try {
      renderResult(kind, JSON.parse(data));
    } catch (e) {
      showError("结果解析失败：" + e.message);
    }
  } else if (event === "error") {
    setStatus("error", "失败");
    showError(data);
  }
}

/* ---------- 结果渲染 ---------- */
function renderResult(kind, result) {
  const pass = kind === "waybill" ? result.sameWaybill
    : kind === "receipt" ? result.customerReceipt
    : result.receiptNo != null;
  const stamp = $("stamp");
  stamp.textContent = kind === "waybill"
    ? (pass ? "同一运单" : "非同一运单")
    : kind === "receipt"
      ? (pass ? "客户回单" : "非客户回单")
      : (pass ? "识别成功" : "未识别出回单号");
  stamp.className = "stamp " + (pass ? "pass" : "fail");
  // 重新触发盖章动画
  stamp.style.animation = "none";
  void stamp.offsetWidth;
  stamp.style.animation = "";

  const conf = Math.max(0, Math.min(1, result.confidence ?? 0));
  $("confVal").textContent = (conf * 100).toFixed(0) + "%";
  const bar = $("confBar");
  bar.classList.toggle("low", !pass);
  bar.style.width = "0";
  requestAnimationFrame(() => { bar.style.width = conf * 100 + "%"; });

  $("reason").textContent = result.reason || "（无判定理由）";

  const table = $("fieldTable");
  const features = $("features");
  const extractNo = $("extractNo");
  const extractTable = $("extractTable");
  extractNo.hidden = kind !== "extract";
  extractTable.hidden = kind !== "extract";
  if (kind === "waybill") {
    features.innerHTML = "";
    const rows = result.fieldComparisons || [];
    table.hidden = rows.length === 0;
    table.querySelector("tbody").innerHTML = rows.map((f) => `
      <tr>
        <td>${escapeHtml(f.fieldName ?? "")}</td>
        <td>${escapeHtml(f.companyValue ?? "—")}</td>
        <td>${escapeHtml(f.customerValue ?? "—")}</td>
        <td><span class="verdict-tag ${escapeHtml(f.verdict ?? "")}">${escapeHtml(f.verdict ?? "")}</span></td>
        <td>${escapeHtml(f.comment ?? "")}</td>
      </tr>`).join("");
  } else if (kind === "receipt") {
    table.hidden = true;
    features.innerHTML = (result.matchedFeatures || [])
      .map((f, i) => `<span class="feature-chip" style="animation-delay:${i * 0.07}s">✓ ${escapeHtml(f)}</span>`)
      .join("");
  } else {
    table.hidden = true;
    features.innerHTML = "";
    extractNo.textContent = result.receiptNo || "（未识别）";
    const rows = [
      ["回单号", result.receiptNo],
      ["运单号", result.waybillNo],
      ["客户名", result.customerName],
      ["日期", result.shipDate]
    ];
    extractTable.querySelector("tbody").innerHTML = rows.map(([label, value]) =>
      `<tr><td>${escapeHtml(label)}</td><td>${escapeHtml(value ?? "—")}</td></tr>`).join("");
  }
  $("resultCard").hidden = false;
}

/* ---------- 输出区工具 ---------- */
function resetOutput() {
  $("streamText").textContent = "";
  $("resultCard").hidden = true;
  const old = document.querySelector(".error-banner");
  if (old) old.remove();
}

function setStatus(cls, text) {
  const el = $("streamStatus");
  el.className = "status " + cls;
  el.textContent = text;
}

function showError(message) {
  const old = document.querySelector(".error-banner");
  if (old) old.remove();
  const div = document.createElement("div");
  div.className = "error-banner";
  div.textContent = "⚠ " + message;
  document.querySelector(".output").appendChild(div);
}

function setButtonsDisabled(disabled) {
  $("matchBtn").disabled = disabled;
  $("verifyBtn").disabled = disabled;
  $("extractBtn").disabled = disabled;
  $("chatSendBtn").disabled = disabled;
  $("eqaSendBtn").disabled = disabled;
}

function escapeHtml(value) {
  return String(value).replace(/[&<>"']/g, (c) =>
    ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}

/* ---------- 初始化 ---------- */
$("fillSampleBtn").click();
loadSamples();