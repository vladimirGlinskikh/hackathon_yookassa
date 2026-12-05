const sample = "Марине Ивановой счёт: 2 худи по 3500 и доставка 500, скидка 10%, оплатить до пятницы, в описании заказ 184";
const log = document.querySelector("#log");
const tools = document.querySelector("#tools");
const message = document.querySelector("#message");
let conversationId = sessionStorage.getItem("kassir-id") || null;

document.querySelector("#sample").addEventListener("click", () => {
    message.value = sample;
    message.focus();
});

document.querySelector("#composer").addEventListener("submit", (event) => {
    event.preventDefault();
    send(message.value.trim());
    message.value = "";
});

document.querySelector("#confirm").addEventListener("click", () => send("Подтверждаю, выставляй счёт"));
document.querySelector("#override").addEventListener("click", () => send("Всё равно выстави счёт"));
document.querySelector("#cancel").addEventListener("click", () => send("Отмена"));

loadShop();

async function loadShop() {
    const shop = await fetch("/api/shop").then((response) => response.json());
    document.querySelector("#shop").textContent = shop.shopName;
    const mode = shop.mode === "live" ? "Боевой MCP ЮKassa" : "Демо: ссылка открывается здесь, не в ЮKassa";
    const brain = shop.gigachat ? "GigaChat-2-Max" : "Резервный разбор: нет GIGACHAT_API_KEY";
    document.querySelector("#mode").textContent = mode + ". " + brain + ".";
}

async function send(text) {
    if (!text) {
        return;
    }
    add("user", text);
    const response = await fetch("/api/chat", {
        method: "POST",
        headers: {"Content-Type": "application/json"},
        body: JSON.stringify({conversationId, message: text})
    });
    const data = await response.json();
    conversationId = data.conversationId;
    sessionStorage.setItem("kassir-id", conversationId);
    add("bot", data.reply);
    renderDraft(data.draft);
    renderInvoice(data.invoice);
    renderTools(data.tools);
}

function add(role, text) {
    const item = document.createElement("li");
    item.className = "bubble " + role;
    item.textContent = text;
    log.append(item);
    log.scrollTop = log.scrollHeight;
}

function renderDraft(draft) {
    const box = document.querySelector("#draft");
    if (!draft) {
        box.hidden = true;
        return;
    }
    box.hidden = false;
    const lines = draft.lines.map((line) => line.title + " — " + line.quantity + " × " + line.discountUnit).join("\n");
    const duplicates = draft.duplicates.length
        ? "<p class=\"warn\">" + escapeHtml(draft.duplicates.join("\n")) + "</p>"
        : "";
    document.querySelector("#draft-body").innerHTML = "<p><strong>" + escapeHtml(draft.customer) + "</strong></p><pre>"
        + escapeHtml(lines) + "</pre><p class=\"sum\">" + escapeHtml(draft.amount) + "</p><p>до "
        + escapeHtml(draft.dueDate) + "</p><p>" + escapeHtml(draft.description) + "</p>" + duplicates;
    document.querySelector("#override").hidden = draft.duplicates.length === 0;
}

function renderInvoice(invoice) {
    const box = document.querySelector("#invoice");
    if (!invoice || !invoice.url) {
        box.hidden = true;
        return;
    }
    box.hidden = false;
    const labels = {pending: "ждёт оплаты", succeeded: "оплачен", canceled: "отменён"};
    const state = labels[invoice.status] || invoice.status;
    document.querySelector("#invoice-body").innerHTML = "<p>" + escapeHtml(invoice.id) + " · " + escapeHtml(state)
        + "</p><p class=\"sum\">" + escapeHtml(invoice.amount) + "</p><a class=\"link\" href=\""
        + escapeHtml(invoice.url) + "\">Открыть ссылку для покупателя</a>";
}

function renderTools(calls) {
    tools.replaceChildren();
    if (!calls || calls.length === 0) {
        const empty = document.createElement("li");
        empty.textContent = "Пока нет";
        tools.append(empty);
        return;
    }
    for (const call of calls) {
        const item = document.createElement("li");
        item.textContent = call.name + " · " + call.source + " — " + call.summary;
        tools.append(item);
    }
}

function escapeHtml(value) {
    return String(value ?? "").replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll(">", "&gt;");
}
