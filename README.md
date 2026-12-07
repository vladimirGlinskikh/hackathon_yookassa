# Кассир в переписке

![Как работает агент](src/main/resources/static/presentation/how-it-works.jpg)

![Подключение магазина без своей разработки](src/main/resources/static/presentation/easy-connect.jpg)

Spring Boot-приложение: продавец пишет заказ обычным языком, видит черновик с посчитанной суммой и после явного подтверждения получает ссылку на счёт ЮKassa. Покупатель открывает ссылку и платит сам.

В запущенном приложении те же плакаты открываются по ссылке «Презентация» и по адресу http://localhost:8080/presentation.html.

Другой магазин подключается переменными окружения. Код менять не нужно. Пример второго магазина: `examples/second-shop.env`. Текст для питча лежит в `PITCH.md`.

Стек: Java 21, Spring Boot 4.1.1, Spring AI 2.0.1, стартер GigaChat, MCP-клиент ЮKassa, H2.

## Запуск

Нужны Java 21 и Maven 3.9. Запускать из корня: путь к сертификату GigaChat относительный (`certs/russian_trusted_root_ca.cer`).

```bash
test -f .env || cp .env.example .env
# один раз вписать SHOP_NAME, GIGACHAT_API_KEY, YOOKASSA_MCP_TOKEN
mvn spring-boot:run
```

Открыть http://localhost:8080. `DotenvLoader` читает `.env` из рабочей папки и не переписывает его. Повторный `cp .env.example .env` затирает уже вписанные ключи. `.env` в git не попадает.

Пустой `GIGACHAT_API_KEY` и `YOOKASSA_MODE=demo` — репетиция без ключей. Суммы, подтверждение и проверка дубля те же.

```bash
mvn test
```

`KassirScenarioTest` гоняет фразу Марины на `RulesBrain` и `DemoYooKassaPort`, без сети: черновик 6 800 ₽ до 11 декабря 2026, подтверждение, оплата по ссылке, статус «оплачен», отказ на повтор и второй счёт только после «всё равно».

## Пример, на котором завязаны тесты

> Марине Ивановой счёт: 2 худи по 3500 и доставка 500, скидка 10%, оплатить до пятницы, в описании заказ 184.

Скидка 10% без слов «на всё» считается на товары. Доставка остаётся полной: 2 × 3500 × 0,9 + 500 = **6 800,00 ₽**. «До пятницы» при «сегодня» = суббота 5 декабря 2026 — это 11 декабря 2026, 23:59 `Europe/Moscow`. Сумму считает `InvoiceCalculator` (`BigDecimal`, `HALF_UP`). Модель сумму не выбирает.

## Ход одного сообщения

`POST /api/chat` попадает в `ChatController`. Дальше:

1. `Confirmation` решает, это отмена, подтверждение или «всё равно» поверх дубля. Флаги кладутся в `TurnContext` на время запроса.
2. `KassirBrain.reply` отвечает. С ключом GigaChat это `GigaChatBrain` (модель GigaChat-2-Max). Без ключа, без `ChatClient` или если модель упала — `RulesBrain`. Страница показывает, какой разбор сейчас работает, и не называет правила GigaChat.
3. Модель вызывает инструменты `KassirTools`. Они ходят в `InvoiceService`, а не в MCP напрямую.
4. `propose_from_text` разбирает текст (`OrderParser`), считает черновик и проверяет дубль (`DuplicateGuard`). Черновик живёт в памяти диалога (`ConversationBook`).
5. `issue_current_draft` создаёт счёт только если этот ход подтверждён и черновик уже есть. Сырые `create_invoice` и `create_payment` модели не отдаются.
6. Ответ уходит вместе с черновиком, последним счётом и трассой инструментов (`ToolTrace`).

Подтверждение: «да», «ок», «окей», «хорошо», «выставляй», «выстави», «подтверждаю», либо фраза содержит «подтверждаю» / «выставляй счёт» / «выстави счёт». Поверх дубля: «всё равно» или «несмотря на дубль». «Отмена» снимает черновик.

## Куда смотреть в коде

| Пакет | За что отвечает |
| --- | --- |
| `web.ChatController` | Чат, демо-страница оплаты `/pay/{id}`, возврат после оплаты |
| `agent` | Мозг, инструменты, черновик диалога, журнал дублей, тексты ответов |
| `domain` | Разбор заказа, деньги, срок, имена, фразы подтверждения |
| `yookassa` | `YooKassaPort`: `DemoYooKassaPort` или `McpYooKassaPort` |
| `ledger` | Выставленные здесь счета. В приложении — JPA/H2 (`JpaInvoiceLedger`), в тестах — `MemoryInvoiceLedger` |
| `config` | Бины, `.env`, выбор мозга и порта (`KassirConfig`, `ShopProperties`) |
| `resources/static` | Страница чата и `/presentation.html` с плакатами |

`KassirConfig` выбирает порт так: `YOOKASSA_MODE=live` требует непустой список MCP-клиентов, иначе старт падает. Иначе поднимается демо-порт. Клиенты Spring AI лежат одним бином `List<McpSyncClient>` (`mcpSyncClients`), а не отдельными бинами.

## Что нельзя размазать по слоям

- Деньги, срок и «создавать или нет» решают `domain` и `InvoiceService`. Промпт только выбирает инструмент.
- Выставление идёт из сохранённого черновика и только если `TurnContext` этого хода вооружён подтверждением. Повтор того же черновика в том же ходе не создаёт второй счёт.
- Один покупатель и та же сумма в тот же календарный день — дубль. Неоплаченный счёт в `get_payments` не виден, списка счетов у MCP нет, поэтому журнал хранит выставленное здесь. `get_payments` ловит ту же сумму, если описание платежа содержит имя покупателя и счёт создали в обход агента. Отменённый счёт дублем не считается. Если список платежей недоступен, ход не блокируется: продавец видит, что сверка с ЮKassa не прошла.
- Повтор той же фразы в тот же день отвечает «Счёт не создаю». Новый заказ при той же сумме проходит фразой «Всё равно выстави счёт».
- «Скидка 10%» — на товары, доставка полная. «Скидка на всё» — и на доставку.

## Демо и боевой режим

| | `demo` | `live` |
| --- | --- | --- |
| Когда | `YOOKASSA_MODE=demo` (по умолчанию) | `YOOKASSA_MODE=live` и `YOOKASSA_MCP_ENABLED=true` |
| Порт | `DemoYooKassaPort` | `McpYooKassaPort` → `https://mcp.yookassa.ru` |
| Ссылка | `/pay/{id}` этого сервиса | адрес ЮKassa |
| Кнопка «Оплатить» | ставит статус `succeeded` | не срабатывает, платит страница ЮKassa |

Заголовок `Authorization: Bearer <YOOKASSA_MCP_TOKEN>` добавляет `McpSyncHttpClientRequestCustomizer`. Токен — из кабинета ЮKassa (MCP), не секретный ключ API и не shopId. Путь по умолчанию `/`: `/mcp` у этого сервера отвечает 404.

Инструменты MCP, которые вызывает порт: `create_payment`, `get_payment`, `get_payments`, `create_invoice`, `get_invoice`, `get_refund`, `get_refunds`. Создать возврат, рекуррентный платёж, чек, двухстадийный платёж или выплату этот MCP не даёт. Вопрос про возвраты показывает список.

Инструменты, которые видит модель: `propose_from_text`, `issue_current_draft`, `create_simple_payment`, `list_open_invoices`, `list_payments_today`, `list_refunds_today`, `get_payment`, `get_refund`.

## HTTP

| Метод | Путь | Зачем |
| --- | --- | --- |
| `GET` | `/` | Страница чата |
| `GET` | `/api/shop` | Название магазина, режим, имя мозга, таймзона |
| `POST` | `/api/chat` | Тело: `{ "message", "conversationId" }`. Пустой `conversationId` открывает новый диалог |
| `GET` | `/pay/{id}` | Страница счёта. В демо здесь кнопка оплаты |
| `POST` | `/pay/{id}` | В демо помечает счёт оплаченным и уводит на `/paid/{id}` |
| `GET` | `/paid/{id}` | Редирект на `/?paid={id}` |
| `GET` | `/api/paid/{id}` | Статус счёта из журнала |

Журнал H2 — файл `./data/kassir` в рабочей папке, в git не входит. Диалоги в базе не хранятся: `ConversationBook` в памяти процесса.

## Переменные

| Переменная | Зачем |
| --- | --- |
| `SHOP_NAME` | Название на странице и в подсказке модели |
| `SHOP_TIMEZONE` | Календарный день для «сегодня» и «до пятницы». По умолчанию `Europe/Moscow` |
| `GIGACHAT_API_KEY` | Authorization key из GigaChat Studio. Пустой ключ включает `RulesBrain` |
| `GIGACHAT_SCOPE` | `GIGACHAT_API_PERS`, `GIGACHAT_API_B2B` или `GIGACHAT_API_CORP` |
| `GIGACHAT_UNSAFE_SSL` | `false` и сертификат НУЦ в `certs/` — обычный вариант |
| `YOOKASSA_MCP_TOKEN` | Токен MCP из кабинета ЮKassa |
| `YOOKASSA_MCP_URL` | `https://mcp.yookassa.ru` |
| `YOOKASSA_MCP_ENDPOINT` | По умолчанию `/` |
| `YOOKASSA_MODE` | `demo` или `live` |
| `YOOKASSA_MCP_ENABLED` | `true` только вместе с `live` и токеном |
| `KASSIR_PUBLIC_URL` | Адрес для кнопки «Вернуться на сайт» после оплаты ЮKassa. Пустой — берётся из запроса |
| `PORT` | Порт HTTP, по умолчанию `8080` |

## Образ

```bash
docker build -t kassir-v-perepiske .
docker run --rm -p 8080:8080 --env-file .env kassir-v-perepiske
```

Процесс стартует из `/app`, сертификат НУЦ лежит в `/app/certs`.
