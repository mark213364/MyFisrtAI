# MyFisrtAI Minecraft Agent (experimental)

Отдельный Node.js-процесс для настоящего Minecraft Java игрока на Paper. Это НЕ Cloudflare Worker: Mineflayer требует постоянного TCP-соединения, поэтому запускается в среде, где разрешены Node.js и исходящие TCP-соединения.

## Текущий этап

- Подключение через Mineflayer (экспериментальная сборка с заявленной поддержкой 26.3).
- Наблюдение за игроками и базовым состоянием персонажа.
- Локальная модель отношений в памяти процесса (пока без постоянного хранилища).
- Ограничитель действий: никаких OP/консольных команд, WorldEdit, WorldGuard bypass или произвольного выполнения команд.
- Автономность по умолчанию выключена до настройки правил и тестирования.

## Запуск

1. Установить Node.js 20+.
2. Скопировать .env.example в .env и заполнить параметры.
3. Установить зависимости: `npm install`.
4. Запустить: `npm start`.

Не публикуйте `.env`. Для сервера с `online-mode=false` используйте `MC_AUTH=offline` и уникальный `MC_USERNAME` (до 16 символов). Microsoft-аккаунт и лицензия для такого входа не требуются. В offline-mode ник не подтверждается Microsoft: другой игрок потенциально может подделать имя бота. Защитите ник средствами серверной авторизации/allowlist и не выдавайте боту OP. Не используйте одинаковые имена в тестовом и основном окружении.

## Версия 26.3

Upstream Mineflayer README сейчас перечисляет поддержку до 26.1. В package.json пока используется сторонний форк, который заявляет поддержку 26.3. Это экспериментальная зависимость: перед подключением к основному публичному серверу проверяйте её на тестовом сервере и фиксируйте lock-файл.

## Следующие этапы

1. Проверить подключение и парсинг чата.
2. Добавить постоянную БД памяти и отношений.
3. Подключить Gemini как планировщик высокоуровневых целей с валидацией действий.
4. Добавить pathfinder, инвентарь, выживание и социальное поведение.
5. Интегрировать только публичные возможности плагинов, доступные обычному игроку.

## Telegram remote control

The agent polls the authenticated Worker endpoint every 10 seconds. Configure these variables in the MCServerHost Node.js environment (or in the `.env` file):

```env
MC_CONTROL_URL=https://myfirstai.islamgaliev-maksim12.workers.dev
MC_AGENT_TOKEN=0ab8f35d8384310dfac5bde14a689afcc91f0b63ca6577f6829a10a84b955653
MC_HOST=your-server-address
MC_PORT=25565
MC_AUTH=offline
MC_VERSION=26.3
```

Keep `MC_AGENT_TOKEN` private. Do not commit the real `.env` file or share the token in Minecraft chat. Start the process with `npm install` and `npm start`. Then use `/minecraft start`, `/minecraft stop`, and `/minecraft status` in the Telegram bot. The agent reports its connection state to the Worker. A running Node.js process on the host is required; Telegram cannot start a process on MCServerHost until this agent is installed and running.
