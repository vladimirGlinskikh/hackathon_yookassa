const sample = "Марине Ивановой счёт: 2 худи по 3500 и доставка 500, скидка 10%, оплатить до пятницы, в описании заказ 184";
const log = document.querySelector("#log");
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
showPaidBanner();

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

async function showPaidBanner() {
    const params = new URLSearchParams(location.search);
    let paidId = params.get("paid") || sessionStorage.getItem("kassir-paid");
    if (params.get("paid")) {
        sessionStorage.setItem("kassir-paid", params.get("paid"));
        history.replaceState({}, "", "/");
        paidId = params.get("paid");
    }
    if (!paidId) {
        return;
    }
    const banner = document.querySelector("#paid-banner");
    banner.hidden = false;
    banner.textContent = "Проверяю оплату…";
    for (let attempt = 0; attempt < 12; attempt++) {
        try {
            const data = await fetch("/api/paid/" + encodeURIComponent(paidId)).then((response) => response.json());
            if (data.paid) {
                banner.textContent = "Оплата прошла успешно" + (data.amount ? ": " + data.amount : ".");
                sessionStorage.removeItem("kassir-paid");
                return;
            }
            if (data.status === "missing") {
                banner.textContent = "Не нашёл этот платёж. Если оплата прошла, спросите статус в переписке.";
                return;
            }
        } catch (error) {
            banner.textContent = "Не удалось проверить оплату. Спросите статус в переписке.";
            return;
        }
        await new Promise((resolve) => setTimeout(resolve, 2000));
    }
    banner.textContent = "Оплата ещё не подтверждена. Если вы уже заплатили, спросите статус в переписке.";
}

function escapeHtml(value) {
    return String(value ?? "").replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll(">", "&gt;");
}
