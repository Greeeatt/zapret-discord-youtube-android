# Матрица совместимости исходных стратегий — Android без root

Статусы в таблице относятся к наличию stream-level аналога в компиляторе профилей. Это не сертификат прохождения DPI и не результат теста в реальной сети. На дату создания порта сетевые тесты физических устройств ещё не выполнялись.

| Исходная стратегия | Безroot TCP stream-аналог | Raw/UDP часть | Статус |
|---|---|---|---|
| general.bat | multisplit → TPWS split | fake, seqovl, QUIC/UDP actions недоступны | Частично; сеть не проверена |
| general (ALT).bat | fakedsplit → только split часть | fake и send недоступны | Частично; сеть не проверена |
| general (ALT2).bat | multisplit → TPWS split | fake и seqovl недоступны | Частично; сеть не проверена |
| general (ALT3).bat | Нет TCP stream action | fake/hostfakesplit недоступны | Не переносится; сеть не проверена |
| general (ALT4).bat | multisplit → TPWS split | fake и UDP length action недоступны | Частично; сеть не проверена |
| general (ALT5).bat | multidisorder → TPWS disorder | fake, udplen, syndata недоступны | Частично; сеть не проверена |
| general (ALT6).bat | multisplit → TPWS split | fake/seqovl недоступны | Частично; сеть не проверена |
| general (ALT7).bat | multisplit → TPWS split | fake, QUIC upgrade, syndata недоступны | Частично; сеть не проверена |
| general (ALT8).bat | Нет TCP stream action | fake raw недоступен | Не переносится; сеть не проверена |
| general (ALT9).bat | multidisorder → TPWS disorder | fake, send, hostfakesplit недоступны | Частично; сеть не проверена |
| general (ALT10).bat | Нет TCP stream action | fake raw недоступен | Не переносится; сеть не проверена |
| general (ALT11).bat | multisplit → TPWS split | fake/UDP length недоступны | Частично; сеть не проверена |
| general (ALT12).bat | multisplit → TPWS split | fake/hostfakesplit недоступны | Частично; сеть не проверена |
| general (ALT13).bat | multisplit → TPWS split | fake, QUIC upgrade, hostfakesplit недоступны | Частично; сеть не проверена |
| general (ALT14).bat | multidisorder → TPWS disorder | fake и UDP length недоступны | Частично; сеть не проверена |
| general (EXP).bat | multisplit → TPWS split | fake, send, UDP length, hostfakesplit недоступны | Частично; сеть не проверена |
| general (FAKE TLS AUTO).bat | multidisorder → TPWS disorder | fake и UDP length недоступны | Частично; сеть не проверена |
| general (FAKE TLS AUTO ALT).bat | fakedsplit → только split часть | fake и send недоступны | Частично; сеть не проверена |
| general (FAKE TLS AUTO ALT2).bat | multisplit → TPWS split | fake raw недоступен | Частично; сеть не проверена |
| general (FAKE TLS AUTO ALT3).bat | multisplit → TPWS split | fake и QUIC upgrade недоступны | Частично; сеть не проверена |
| general (FAKE TLS AUTO ALT4).bat | multisplit/multidisorder → TPWS split/disorder | fake и QUIC upgrade недоступны | Частично; сеть не проверена |
| general (SIMPLE FAKE).bat | Нет TCP stream action | fake/hostfakesplit недоступны | Не переносится; сеть не проверена |
| general (SIMPLE FAKE ALT).bat | Нет TCP stream action | fake raw недоступен | Не переносится; сеть не проверена |
| general (SIMPLE FAKE ALT2).bat | Нет TCP stream action | fake raw недоступен | Не переносится; сеть не проверена |

## Общие ограничения

- multisplit переводится в TPWS split-position; multidisorder переводится в split-position + disorder. Эти операции действуют на TCP-поток, не на оригинальные IP-пакеты.
- fakedsplit переводит только split-position часть; fake packet component остаётся несовместимым.
- Общий WinDivert --wf-tcp-out пересекается с --filter-tcp каждого профиля. Неподдерживаемые выражения портов не расширяются автоматически — профиль исключается/диагностируется.
- Game Filter UDP, Discord Voice UDP, QUIC initial fake и raw .bin fake не исполняются в текущем no-root backend.
- YouTube WS disabled/ws-fake/ws-disorder/ws-disorder2 сохранены в UI. WS disorder режимы переводятся в TPWS TLS stream split/disorder. Fake blob, bad seq/ack, wssize compensation/retry не переносятся.
- Все 24 BAT-файла остаются исходными; компилятор использует их как read-only источник параметров.
- Стратегия считается реально проверенной только после проверки конкретного APK на устройстве, подтверждения логов и end-to-end сетевого теста. На текущем этапе таких результатов нет.
