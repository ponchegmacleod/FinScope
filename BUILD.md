# Сборка FinScope

## Быстрый запуск на Windows

Из корня проекта запустите [build-apks.bat](build-apks.bat) двойным щелчком или командой в PowerShell.

```powershell
.\build-apks.bat
```

Скрипт проверяет JDK, Android SDK, Gradle Wrapper и встроенную демобазу. Затем запускает тесты ядра и LAB, по очереди собирает production и lab в Release и Debug. Для каждого APK проверяет подпись, выравнивание, имя приложения и идентификатор пакета. В конце копирует готовые файлы в `dist` и вычисляет SHA-256. При ошибке процесс возвращает ненулевой код. В каталоге могут остаться результаты предыдущей успешной сборки.

| Файл | Идентификатор |
| --- | --- |
| `dist/FinScope.apk` | `dev.finscope` |
| `dist/FinScope-Lab.apk` | `dev.finscope.lab` |
| `dist/debug/FinScope-debug.apk` | `dev.finscope.debug` |
| `dist/debug/FinScope-Lab-debug.apk` | `dev.finscope.lab.debug` |

Обычный запуск делает `dist/SHA256SUMS.txt`. Параметры `-ReleaseOnly` или `-DebugOnly` оставляют один тип сборки с отдельным файлом сумм. Параметр `-Offline` пригоден после первого успешного разрешения всех зависимостей. Gradle может использовать ранее выполненные неизменённые задачи из кэша. Для принудительного повторения тестов выполните `.\gradlew.bat :core:test :labkit:test --rerun-tasks`.

## Инструменты

- Windows PowerShell 5.1 для BAT, JDK 21, Android SDK Platform 37.2, Build Tools 37.0.0. Для проверки на устройстве нужны Platform Tools. SDK и JDK не входят в архив проекта.
- [Android Studio и инструменты SDK](https://developer.android.com/studio) можно установить отдельно. Если доступен `sdkmanager.bat`, установите `"platforms;android-37.2" "build-tools;37.0.0" "platform-tools"` и подтвердите условия SDK установленным у вас способом.
- Укажите `JAVA_HOME` и `ANDROID_HOME`. Путь SDK также можно записать в `local.properties` в корне проекта, например `sdk.dir=C:/Android/Sdk`. Запись `sdk.dir` имеет приоритет. На компьютере сборки скрипт автоматически находит изолированные `%LOCALAPPDATA%\FinScopeBuild\jdk` и `%LOCALAPPDATA%\FinScopeBuild\sdk`.
- Версии проекта закреплены в Gradle Kotlin DSL. Используются Gradle Wrapper 9.8.0, Android Gradle Plugin 9.5.3 и Kotlin 2.4.21. JVM-байткод ориентирован на Java 17. Минимальный Android API 29, целевой API 37. Проект открывается из каталога с `settings.gradle.kts`. При первой сборке необходим доступ к репозиториям Gradle, Google и Maven Central.

## Подпись и обновления

Если параметры подписи не заданы, [scripts/signing.ps1](scripts/signing.ps1) создаёт локальную личную пару в `%LOCALAPPDATA%\FinScopeSigning`. Файл `finscope.p12` хранит ключ, `password.dpapi` содержит защищённый для текущей учётной записи Windows пароль. Папка создаётся с доступом владельца. Закрытый ключ и пароль не включены в Git, APK и исходный архив. Скрипт не выводит пароль и не передаёт его в открытом виде аргументом командной строки.

**Не удаляйте и не заменяйте ключ**, если собираетесь устанавливать обновления поверх этих APK. Сохраните отдельную защищённую резервную копию ключа и пароля до переустановки Windows. Копии файла DPAPI самой по себе недостаточно для переноса в другую учётную запись. Для устройства с уже установленной программой нужен тот же ключ. Перед распространением новой версии увеличьте `versionCode` в `app/build.gradle.kts`. Если локальная пара неполна, сценарий останавливается, не перезаписывая существующую часть.

Для собственного хранилища задайте в окружении процесса обе переменные `FINSCOPE_KEYSTORE` и `FINSCOPE_PASSWORD`. Для конфигурации нужен псевдоним `finscope` с одинаковым паролем ключа и хранилища. На Windows пример с интерактивным вводом пароля выглядит так.

```powershell
$env:FINSCOPE_KEYSTORE = 'D:\Private\finscope.p12'
$secret = Read-Host 'Пароль личного ключа' -AsSecureString
try {
    $env:FINSCOPE_PASSWORD = [System.Net.NetworkCredential]::new('', $secret).Password
    .\build-apks.bat -ReleaseOnly
} finally {
    $secret.Dispose()
    Remove-Item Env:\FINSCOPE_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:\FINSCOPE_KEYSTORE -ErrorAction SilentlyContinue
}
```

## Прямые команды Gradle

Для подписанного Release при прямом запуске требуется то же окружение подписи. Без двух переменных Gradle может создать неподписанный Release. Для готовых установочных файлов пользуйтесь BAT. В Linux и macOS замените `.\gradlew.bat` на `./gradlew`.

```powershell
.\gradlew.bat :core:test :labkit:test
.\gradlew.bat :app:assembleProductionDebug
.\gradlew.bat :app:assembleLabDebug
.\gradlew.bat :app:assembleProductionRelease
.\gradlew.bat :app:assembleLabRelease
```

Артефакты Gradle находятся в `app/build/outputs/apk/<flavor>/<тип>/`. Файлы соответствия обфускации R8 создаются в `app/build/outputs/mapping/productionRelease` и `app/build/outputs/mapping/labRelease`. Лабораторный модуль подключён через `labImplementation`. Общие тесты используют один `:core` для обеих редакций.

## Тестирование на Android

Выберите отдельный эмулятор с синтетическими данными. Для локального запуска через Gradle подключите только нужное тестовое устройство. При наличии нескольких устройств укажите конкретный серийный номер в `ANDROID_SERIAL` или используйте команды ADB с `-s`. Установка тестов не входит в стандартный BAT.

```powershell
.\gradlew.bat :app:connectedProductionDebugAndroidTest :app:connectedLabDebugAndroidTest
```

`DeviceIntegrationTest` проверяет тестовые выписки, уведомления, шифрование, обновление схемы, откат транзакции и переносимую копию. Он создаёт собственную временную БД. Для прохода по интерфейсу в чистой отладочной установке дайте тестовому процессу аргумент `synthetic=true` на отдельном эмуляторе.

```powershell
.\gradlew.bat :app:connectedProductionDebugAndroidTest :app:connectedLabDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.synthetic=true"
```

Прогон на реальном документе Беларусбанка опционален и выполняется локально на JVM. Он требует переменной `FINSCOPE_TEST_BB` с полным путём к **тому же макету**. Проверка сверяет распознанные строки, промежуточные остатки и обороты конкретного образца. В остальных запусках этот тест пропускается. Не добавляйте личные документы в `samples`, ресурсы, журналы или Git.

## Повторное создание учебных файлов

Файлы уже входят в исходный проект. Задача `.\gradlew.bat :labkit:fixtures` заново создаёт наборы из генератора и сжатую демоисторию `app/src/main/assets/demo.packed`. Для двухстраничного учебного PDF с колонками Беларусбанка используется отдельная команда `python scripts/example-pdf.py "C:\путь\DejaVuSans.ttf"` с библиотекой ReportLab. Она не читает банковские документы.

Учебный [XML JPK_WB](samples/TEST-PKO-JPK-WB.xml) хранится в проекте отдельно. Генератор его не заменяет. Испытания с параметром `synthetic=true` на чистой отладочной установке включают отправку двух вымышленных выписок через Android, их совместный импорт и отмену. Временные файлы и созданные этим тестом счета удаляются после проверки. Основное условие запуска этого сценария — пустая личная база отладочного приложения.

Результаты фактических проверок и границы подтверждённой работы приведены в [TEST_RESULTS.md](TEST_RESULTS.md).

## Перенос проекта

Для создания архива исходного кода выполните `python scripts/package-source.py` из корня проекта с Python 3.10 или новее. Это отдельная необязательная операция. Скрипт проверяет состав и содержимое `dist/FinScope-source.zip`, а также записывает `dist/source.sha256`. В архив включены Gradle Wrapper, три модуля, схемы Room, учебные файлы и инструкции. Локальные настройки SDK, подпись, банковские документы и сборочные каталоги в него не включаются. На другой машине распакуйте в отдельный каталог и укажите пути SDK и JDK. Ссылки на APK из README станут доступны после локального запуска BAT.

## Публикация обновлений

Для официальной сборки используйте тот же ключ подписи. Увеличьте `versionCode` и `versionName` (формат X.Y.Z) в `app/build.gradle.kts`, сохраните изменения в Git и отправьте коммит в `main`. Из чистой рабочей папки с авторизованным GitHub CLI запустите в PowerShell

```powershell
.\scripts\publish-release.ps1 -Notes "Описание изменений"
```

Скрипт собирает обе версии, проверяет их соответствие и публикует тег `vX.Y.Z`, два подписанных APK, `release.sha256` и `update.json`. Для уже собранного релиза того же коммита можно указать `-UseExisting`. Клиенты читают [манифест последнего выпуска](https://github.com/ponchegmacleod/FinScope/releases/latest/download/update.json). Ключи и пароли остаются локально.
