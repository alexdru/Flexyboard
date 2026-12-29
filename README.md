<a id="ru"></a>

# Flexyboard

**Привычная механика набора. Современный Android. Новая жизнь любимой клавиатуры.**

![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7952B3) ![Android](https://img.shields.io/badge/Android-ARM64-28765A) ![Minimum API](https://img.shields.io/badge/minSdk-31-386780) ![Status](https://img.shields.io/badge/status-MVP-C27D27) [![GPL-3.0-or-later](https://img.shields.io/badge/license-GPL--3.0--or--later-59636E)](LICENSE)

**Русский** · [English](#en) &nbsp; | &nbsp; [Скриншоты](#gallery-ru) · [Что можно запустить](#build-ru) · [Планы](#plan-ru)

Flexyboard — мой личный проект. Я хочу создать удобную и независимую клавиатуру для Android, которая сохранит всё то, за что я когда-то полюбил Fleksy.

> **Status: MVP / Active Development**
>
> На смартфоне я использую приватную сборку MVP. Для сравнительной проверки есть отдельная экспериментальная Android IME на Kotlin. Из публичных исходников она собирается с небольшими синтетическими словарями EN/RU.

## Почему появился Flexyboard

Я пользуюсь Fleksy практически с самого начала её существования — уже больше десяти лет. За это время она стала для меня гораздо большим, чем просто клавиатура.

Когда я промахиваюсь по паре букв, я всё равно продолжаю печатать. Свайпом вправо заканчиваю слово, движением вверх или вниз выбираю другой вариант, а если передумал — одним жестом влево стираю слово целиком. К пространственной автокоррекции и такому ритму редактирования я привык настолько, что на обычных Android-клавиатурах мне до сих пор неудобно.

К сожалению, привычное мне приложение перестало получать полноценные обновления и исчезло из многих мест, откуда его раньше можно было установить. Даже сейчас я регулярно возвращаюсь к последней доступной мне бета-версии Fleksy, несмотря на её возраст и проблемы совместимости с современным Android.

Я много раз искал замену. В других клавиатурах встречались знакомые функции, но ни одна из них не давала мне того же ощущения от набора текста.

Поэтому я решил создать Flexyboard.

## Какой я вижу клавиатуру

Мне хочется открывать её каждый день и сразу писать, не задумываясь, куда нажать. Сохранить знакомые жесты, умную коррекцию и удобный выбор слов. Дать возможность подстроить внешний вид и отклик под себя. Оставить обработку текста на устройстве.

Flexyboard уже постепенно заменяет мне Fleksy. Именно на своём телефоне я замечаю мелочи, которые особенно важны в длинной переписке. Иногда исправление оказывается неожиданным, иногда редактор в другом приложении ведёт себя иначе. Работы ещё много.

Дальше я хочу развивать эту механику самостоятельно, улучшать дизайн, приватность, скорость и совместимость с новыми устройствами. Для этого я разрабатываю собственный движок на Kotlin.

## Что умеет локальная версия

### Ввод и жесты

- Английская и русская раскладки, пространственный ввод с учётом места касания, автокоррекция и подсказки следующего слова.
- Свайп вправо добавляет пробел, влево удаляет слово. Вертикальные жесты переключают варианты.
- Удерживайте пробел, чтобы управлять курсором как на трекпаде, или букву, чтобы выбрать дополнительный символ.
- Слова можно добавлять в личный словарь. Автоматическое запоминание настраивается, его результат пока зависит от движка.

### Одна панель расширений

Свайп по верхней панели меняет страницу. На ней доступны подсказки, инструменты редактирования, цифровой ряд, быстрые настройки, эмодзи, история буфера и шаблоны. Можно менять порядок, скрывать страницы и выбирать стартовую.

Поиск эмодзи понимает русский и английский. Частые фразы можно сохранить как шаблоны, а нужные записи буфера — закрепить.

### Внешний вид и отклик

Настройки используют Material 3 Expressive. Для клавиатуры есть Material You, светлая и тёмная темы, AMOLED, минималистичный режим и собственные цвета. Настраиваются высота, скругление клавиш, боковые поля, тактильный отклик и чувствительность свайпов.

### Языки и приватность

В менеджере языков можно проверить локальные ресурсы, выбрать язык и порядок переключения. Для каждого языка есть личный словарь. В системных настройках Android можно отдельно включить локальную проверку орфографии Flexyboard для EN и RU.

Ввод, коррекция и предсказания обрабатываются на устройстве. Текущая IME работает без разрешения на интернет и не отправляет набираемый текст на серверы. История буфера включается по желанию. Её записи и шаблоны хранятся в зашифрованном виде с ключом из Android Keystore. В будущем возможна загрузка проверенных языковых ресурсов по запросу пользователя.

<a id="gallery-ru"></a>

## Скриншоты

Локальная сборка на эмуляторе Android API 37. На снимках клавиатуры показана только область ввода. В буфере и шаблонах — тестовые записи.

| Настройки | Языки | Внешний вид |
| :---: | :---: | :---: |
| ![Настройки](docs/images/main.png) | ![Языки](docs/images/languages.png) | ![Внешний вид](docs/images/appearance.png) |

| Подсказки EN | Material You · 120% | AMOLED · RU |
| :---: | :---: | :---: |
| ![Подсказки EN](docs/images/keyboard.png) | ![Material You · 120%](docs/images/theme-material-you-120.png) | ![AMOLED · RU](docs/images/russian-letters-amoled.png) |

| Редактирование | Эмодзи |
| :---: | :---: |
| ![Редактирование](docs/images/editing.png) | ![Эмодзи](docs/images/emoji-catalog.png) |

| История буфера | Шаблоны |
| :---: | :---: |
| ![История буфера](docs/images/clipboard-history.png) | ![Шаблоны](docs/images/snippets-extension.png) |

## Технологии и совместимость

Kotlin, Android SDK, InputMethodService и Canvas для клавиатуры, Jetpack Compose, Material 3 Expressive и Navigation 3 для настроек. Сборка использует Gradle. Независимый прототип работает на Kotlin/JVM.

Локальная версия ориентирована на ARM64, minSdk 31, targetSdk 37, compileSdk 37.2. Основные проверки проходят на Android API 37 со страницами памяти 4 КиБ. На устройствах со строгим режимом 16 КиБ текущий движок использовать нельзя. Совместимость с отдельными редакторами и точность жестов ещё требуют проверки.

<a id="plan-ru"></a>

## Планы

Список готовых возможностей описывает локальный MVP. Экспериментальная Kotlin IME проходит отдельную сравнительную приёмку.

- [x] Android-приложение с настройками Material 3 Expressive и оформлением клавиатуры
- [x] Набор и редактирование жестами, единая панель расширений
- [x] Каталог эмодзи, история буфера и шаблоны
- [x] Личный словарь и локальная орфография
- [x] Автономное ядро Kotlin/JVM и симулятор редактора
- [x] Проверить экспериментальные полноразмерные словари EN/RU и контекстную модель
- [x] Реализовать независимое персональное обучение на Kotlin/JVM
- [ ] Улучшить автоматическое исправление смешанных ошибок и покрытие русских предсказаний
- [ ] Заменить закрытые зависимости и расширить совместимость с Android
- [ ] Проверить строгий режим 16 КиБ и оптимизировать производительность
- [ ] Выпустить первый полностью независимый публичный APK

<a id="build-ru"></a>

## Независимый движок и сборка

[Ядро Kotlin/JVM](prototype/) работает в симуляторе редактора. Оно обрабатывает раскладки EN/RU, касания, жесты, composing и выбор вариантов. В прототипе есть локальный персональный словарь с ручным добавлением, частотой использования и предсказанием следующего слова. Автоматическое обучение учитывает подтверждённое продолжение ввода. Проверки включают восстановление словаря в новом JVM-процессе и защищённые поля. Для запуска понадобятся JDK 17 или новее, оболочка sh и локальный компилятор Kotlin/JVM (проверенная версия 2.4.21) либо уже заполненный кеш компилятора Gradle. Из корня проекта выполните

```sh
sh prototype/verify.sh
```

Проверка собирает временную копию без Android SDK и загрузки данных, затем выполняет 33 сценария спецификации и тесты языкового индекса. Аргумент `bench` добавляет измерения исходного эксперимента на 50 словах для каждого языка. Для полноразмерных EN/RU словарей есть отдельный локальный конвейер. [Спецификация движка](docs/INPUT_ENGINE_SPEC.md) · [Сборка и языковой эксперимент](docs/BUILDING.md)

Из публичного набора можно собрать экспериментальный APK командой `./gradlew --offline -PkotlinEngineOnly :app:verifyKotlinDebugArtifact`. Пакет `com.flexyboard.app.kotlin` устанавливается рядом с основным `com.flexyboard.app`. Для локального сравнения доступны полноразмерные FLM1. [Требования, команды сборки и языковые ресурсы](docs/BUILDING.md#experimental-android-ime)

## Участие в разработке

Особенно полезны воспроизводимые примеры ошибок EN/RU и проверки доступности. [Как помочь](CONTRIBUTING.md) · [Сборка и тестирование](docs/BUILDING.md) · [Приватность](docs/PRIVACY.md)

## Лицензия

Собственный код и материалы Flexyboard в этом репозитории распространяются по GNU General Public License версии 3 или, по вашему выбору, любой более поздней версии (`GPL-3.0-or-later`). [Полный текст GPLv3](LICENSE). Условия сторонних компонентов описаны отдельно. [Уведомления и лицензии](THIRD_PARTY_NOTICES.md).

## Благодарность Fleksy

Этот проект появился благодаря моей многолетней любви к оригинальной клавиатуре Fleksy. Я с большим уважением отношусь к её разработчикам и к тому, насколько естественным им удалось сделать набор текста.

Flexyboard — независимый неофициальный проект, не связанный с разработчиками Fleksy. Мне хочется сохранить и развить идеи клавиатуры, которой я действительно люблю пользоваться.

---

<a id="en"></a>

# Flexyboard

**Familiar typing mechanics. Modern Android. A new life for a beloved keyboard.**

![Kotlin](https://img.shields.io/badge/Kotlin-2.4.21-7952B3) ![Android](https://img.shields.io/badge/Android-ARM64-28765A) ![Minimum API](https://img.shields.io/badge/minSdk-31-386780) ![Status](https://img.shields.io/badge/status-MVP-C27D27) [![GPL-3.0-or-later](https://img.shields.io/badge/license-GPL--3.0--or--later-59636E)](LICENSE)

[Русский](#ru) · **English** &nbsp; | &nbsp; [Screenshots](#gallery-en) · [What you can run](#build-en) · [Roadmap](#plan-en)

Flexyboard is my personal project to build a comfortable, independent Android keyboard that preserves everything I originally loved about Fleksy.

> **Status: MVP / Active Development**
>
> My smartphone uses the private MVP build. A separate experimental Android IME with the Kotlin engine is available for comparison. The public sources build it with small synthetic EN/RU dictionaries.

## Why Flexyboard exists

I've been using Fleksy since its early days, more than ten years ago. Over that time, it has become much more than just a keyboard to me.

When I miss a couple of letters, I keep typing. I swipe right to finish the word, up or down to pick an alternative, and left to erase the whole word if I change my mind. Spatial autocorrection and that rhythm of editing have shaped my typing habits so much that conventional Android keyboards still feel awkward.

Unfortunately, the app I came to love stopped receiving meaningful updates and disappeared from many of the places where I used to install it. Even today, I regularly go back to the last Fleksy beta available to me, despite its age and compatibility issues on recent Android versions.

I've looked for alternatives many times. Other keyboards had familiar features, but none felt quite the same under my fingers.

That's why I decided to create Flexyboard.

## Project vision

I want a keyboard I can open every day and start typing on without thinking about where to tap. I want to keep the familiar gestures, smart corrections and easy word selection, give people control over the look and feel, and keep text processing on the device.

Flexyboard is gradually becoming a real alternative to Fleksy for me. Using it on my own phone brings out the little details that matter in a long conversation. Sometimes a correction surprises me, or an editor in another app behaves differently. There's still a lot of work ahead.

I want to keep developing this typing experience independently, improving design, privacy, speed and compatibility with new devices. That's why I'm building an input engine in Kotlin.

## Features of the local build

### Input and gestures

- English and Russian layouts, spatial typing that accounts for where you tap, autocorrection and next-word predictions.
- Swipe right for a space, left to delete a word, or vertically to move through alternatives.
- Hold Space to use the keyboard as a trackpad, or hold a letter to choose a secondary character.
- Add words to your personal dictionary. Automatic learning is configurable and its results still depend on the current engine.

### One extension bar

Swipe across the top bar to switch between Predictions, Editing, Number Row, Quick Settings, Emoji, Clipboard History and Snippets. Reorder or hide pages and choose which one opens first.

Search emoji in English or Russian. Save frequently used phrases as snippets and pin clipboard entries you want to keep.

### Appearance and feedback

The settings app uses Material 3 Expressive. Keyboard themes include Material You, light and dark palettes, AMOLED, a minimal look and custom colors. Adjust keyboard height, key corners, side margins, haptic feedback and swipe sensitivity.

### Languages and privacy

The language manager lets you check local resources, choose a language and set the switching order. Each language has a personal dictionary. You can also select Flexyboard's local English and Russian spell checker in Android settings.

Typing, correction and prediction run on the device. The current IME has no internet permission and sends no typed text to servers. Clipboard history is opt-in. Clipboard history and snippets are encrypted at rest using a key held in Android Keystore. Future versions may support user-requested downloads of verified language resources.

<a id="gallery-en"></a>

## Screenshots

The local build on an Android API 37 emulator. Keyboard screenshots show just the input area. Clipboard and snippet entries are synthetic.

| Settings | Languages | Appearance |
| :---: | :---: | :---: |
| ![Settings](docs/images/main.png) | ![Languages](docs/images/languages.png) | ![Appearance](docs/images/appearance.png) |

| EN predictions | Material You · 120% | RU · AMOLED |
| :---: | :---: | :---: |
| ![EN predictions](docs/images/keyboard.png) | ![Material You · 120%](docs/images/theme-material-you-120.png) | ![RU · AMOLED](docs/images/russian-letters-amoled.png) |

| Editing | Emoji |
| :---: | :---: |
| ![Editing](docs/images/editing.png) | ![Emoji](docs/images/emoji-catalog.png) |

| Clipboard history | Snippets |
| :---: | :---: |
| ![Clipboard history](docs/images/clipboard-history.png) | ![Snippets](docs/images/snippets-extension.png) |

## Technology and compatibility

Kotlin, the Android SDK, InputMethodService and Canvas power the keyboard. Settings use Jetpack Compose, Material 3 Expressive and Navigation 3. Gradle handles the Android build. The independent prototype runs on Kotlin/JVM.

The local build targets ARM64 with minSdk 31, targetSdk 37 and compileSdk 37.2. The main test environment runs Android API 37 with 4 KiB memory pages. The current engine is unsuitable for strict 16 KiB environments. Compatibility with individual editors and gesture accuracy still need work.

<a id="plan-en"></a>

## Roadmap

The completed Android features describe the private MVP. The experimental Kotlin IME has its own acceptance tests.

- [x] Modern Android app with Material 3 Expressive settings and customizable keyboard appearance
- [x] Gesture-based typing and editing with a unified extension bar
- [x] Emoji catalog, clipboard history and snippets
- [x] Personal dictionary and local spell checker
- [x] Standalone Kotlin/JVM engine foundation and editor simulator
- [x] Evaluate experimental full-size EN/RU lexicons and a contextual model
- [x] Implement independent personal learning on Kotlin/JVM
- [ ] Improve automatic correction for mixed errors and Russian prediction coverage
- [ ] Remove proprietary runtime dependencies and extend Android compatibility
- [ ] Verify strict 16 KiB compatibility and optimize performance
- [ ] Release the first fully independent public APK

<a id="build-en"></a>

## Independent engine and build

The [Kotlin/JVM engine](prototype/) runs in an editor simulator and handles EN/RU layouts, touch, gestures, composing and candidate selection. The prototype has a local personal dictionary with explicit word additions, usage frequencies and next-word predictions. Automatic learning counts only after the editor confirms that typing continued. Checks cover dictionary recovery in a fresh JVM process and protected fields. You'll need JDK 17 or newer, a POSIX shell and a local Kotlin/JVM compiler (tested with 2.4.21) or a populated Gradle compiler cache. From the project root, run

```sh
sh prototype/verify.sh
```

The script builds a temporary copy without the Android SDK or data downloads, then runs the 33 specification scenarios and language index checks. Add `bench` to measure the original experiment with 50 words per language. A separate local pipeline builds the full-size EN/RU lexicons and context models. [Input engine specification in Russian](docs/INPUT_ENGINE_SPEC.md) · [Build and language model experiments](docs/BUILDING.md)

Build the experimental APK from public sources with `./gradlew --offline -PkotlinEngineOnly :app:verifyKotlinDebugArtifact`. Its package, `com.flexyboard.app.kotlin`, installs alongside `com.flexyboard.app`. Full-size FLM1 models are available for local comparisons. [Build requirements and language resources](docs/BUILDING.md#experimental-android-ime)

## Contributing

Reproducible English and Russian typing examples and accessibility checks are especially helpful. [How to contribute](CONTRIBUTING.md) · [Build and test](docs/BUILDING.md) · [Privacy](docs/PRIVACY.md)

## License

Flexyboard's original code and materials in this repository are licensed under the GNU General Public License, version 3 or, at your option, any later version (`GPL-3.0-or-later`). See the [full GPLv3 text](LICENSE). Third-party components retain their own terms. See [Third-party notices](THIRD_PARTY_NOTICES.md).

## Acknowledgements

This project exists because of my long-standing appreciation for the original Fleksy keyboard. I have great respect for its developers and for how natural they made typing feel.

Flexyboard is an independent, unofficial project with no affiliation to the original Fleksy developers. I want to preserve and build on the ideas behind a keyboard I genuinely enjoy using.

[↑ Русский](#ru) · [↑ English](#en)
