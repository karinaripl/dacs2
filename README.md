# DACS

Система анализа документов и оптимизации хранения. Сканирует файловые источники и S3, определяет дубликаты, признаки старения, персональные данные, сроки хранения и зависимости документов. Агент помогает разобраться в результатах; решения и файловые операции выполняются пользователем явно.

## Запуск и остановка

Установите и запустите Docker Desktop. Подготовка hostname Keycloak, порты и тестовая учётная запись описаны в [инструкции запуска](infra/docs/SETUP.md).

Из корня репозитория:

```bash
mkdir -p testdata
docker compose -f infra/docker-compose.dev.yml up -d --build
```

Откройте <http://localhost:8765/>. При первом запуске сборка образов и загрузка модели могут занять время.

Остановка с сохранением баз и архивов:

```bash
docker compose -f infra/docker-compose.dev.yml down
```

## Структура

| Каталог | Назначение |
| --- | --- |
| `dacs-frontend/` | React, TypeScript, интерфейс и локализация |
| `gateway/` | Вход через Keycloak и маршрутизация запросов |
| `core/` | API, диалоги, рекомендации, сроки хранения, архивы и миграции БД |
| `agents/` | Сбор метаданных, анализ содержимого и поиск персональных данных |
| `infra/` | Docker Compose, Keycloak, MinIO, Ollama и инструкции |
| `autotests/` | Сквозная проверка S3 |
| `tools/` | Генераторы демонстрационных наборов |
| `docs/` | Спецификация системы |

Сервисы находятся в одном репозитории, без Git submodules. У каждого Java-сервиса собственный Maven Wrapper и `pom.xml`.

## Демонстрационные документы

```bash
python3 tools/generate_demo_dataset.py
python3 tools/add_aging_examples.py
```

В разделе «Источники данных» создайте подключение к `DACS_Demo_10000/data` и запустите сканирование. Примеры создаются в `testdata/`, который исключён из Git. Существующие наборы и локальные базы не входят в репозиторий. Подробности — в [описании инструментов](tools/README.md).

## Разработка и проверки

Java-сервисам требуется JDK 25. Например, для Core:

```bash
cd core
./mvnw test
```

Интеграционные тесты Core используют Docker/Testcontainers. Тесты агента запускаются аналогично из `agents/`. Контекстный тест Gateway дополнительно требует доступного Keycloak и переменных настройки из `gateway/src/main/resources/application.yaml`; проверить только сборку можно командой `./mvnw -DskipTests package` из `gateway/`.

Frontend требует Node.js 22:

```bash
cd dacs-frontend
npm ci
npm run build
npm run dev
```

Подробности frontend и API — в [dacs-frontend/README.md](dacs-frontend/README.md). Правила работы с ветками — в [CONTRIBUTING.md](CONTRIBUTING.md).

## Дополнительные инструкции

- [Спецификация системы](docs/DACS_Спецификация_системы_26-11-2026.docx)
- [Сканирование S3](infra/docs/S3-COLLECTION.md)
- [Регистрация в Keycloak](infra/docs/KEYCLOAK-REGISTRATION.md)
- [Тема входа](infra/docs/KEYCLOAK-THEME.md)

Профиль `docker-compose.dev.yml` предназначен для локальной разработки и содержит демонстрационные учётные данные. Локальные `.env`, базы Docker, исходные документы, зависимости и результаты сборки не коммитятся.
