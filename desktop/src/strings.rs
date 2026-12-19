#[derive(Clone, Copy, PartialEq, Eq)]
pub enum AppLang {
    System,
    En,
    Ru,
}

#[allow(dead_code)]
pub struct DesktopStrings {
    pub step_of: fn(usize) -> String,
    pub back: &'static str,
    pub next: &'static str,
    pub choose_sound: &'static str,
    pub drop_audio_here: &'static str,
    pub supported_formats: &'static str,
    pub drag_to_trim: &'static str,
    pub preview: &'static str,
    pub stop: &'static str,
    pub change_file: &'static str,
    pub connect_title: &'static str,
    pub connected_ready: &'static str,
    pub open_case_connect: &'static str,
    pub no_freebuds: &'static str,
    pub pair_first: &'static str,
    pub refresh: &'static str,
    pub switch_device: &'static str,
    pub close_other_apps_hint: &'static str,
    pub check_case_title: &'static str,
    pub left_earbud: &'static str,
    pub right_earbud: &'static str,
    pub in_case: &'static str,
    pub put_back: &'static str,
    pub checking: &'static str,
    pub both_inside_demo: &'static str,
    pub both_inside_ready: &'static str,
    pub put_both_back: &'static str,
    pub put_left_back: &'static str,
    pub put_right_back: &'static str,
    pub checking_case: &'static str,
    pub flash_ready: &'static str,
    pub flash_uploading: &'static str,
    pub flash_done: &'static str,
    pub flash_btn: &'static str,
    pub flash_another: &'static str,
    pub settings: &'static str,
    pub language: &'static str,
    pub lang_auto: &'static str,
    pub lang_en: &'static str,
    pub lang_ru: &'static str,
    pub demo_mode: &'static str,
    pub demo_desc: &'static str,
    pub about: &'static str,
    pub about_desc: &'static str,
    pub supported_devices: &'static str,
    pub version: &'static str,
    pub telegram: &'static str,
    pub close: &'static str,
    pub info_btn: &'static str,
    pub info_title: &'static str,
    pub info_items: &'static [(&'static str, &'static str)],
    pub check_updates: &'static str,
    pub checking_updates: &'static str,
    pub up_to_date: &'static str,
    pub update_available: fn(&str) -> String,
    pub update_check_failed: &'static str,
    pub update_dialog_title: &'static str,
    pub update_dialog_body: fn(&str) -> String,
    pub download: &'static str,
    pub later: &'static str,
}

fn update_en(v: &str) -> String {
    format!("v{v} available — Download")
}

fn update_ru(v: &str) -> String {
    format!("Доступна v{v} — Скачать")
}

fn update_body_en(v: &str) -> String {
    format!("A new version v{v} is available.")
}

fn update_body_ru(v: &str) -> String {
    format!("Вышла новая версия v{v}.")
}

fn step_en(s: usize) -> String {
    format!("Step {s} of 4")
}

fn step_ru(s: usize) -> String {
    format!("Шаг {s} из 4")
}

pub const EN: DesktopStrings = DesktopStrings {
    step_of: step_en,
    back: "Back",
    next: "Next",
    choose_sound: "Choose your sound",
    drop_audio_here: "Drop audio file here",
    supported_formats: "or click to browse (MP3, WAV, OGG, FLAC, M4A)",
    drag_to_trim: "Drag edges to trim, drag box to move",
    preview: "Preview",
    stop: "Stop",
    change_file: "Change file",
    connect_title: "Connect your earbuds",
    connected_ready: "Bluetooth link is ready. Click Next to continue.",
    open_case_connect: "Open the charging case with both earbuds inside, then click Refresh.",
    no_freebuds: "No FreeBuds found",
    pair_first: "Pair your earbuds in Windows Bluetooth settings, then click Refresh.",
    refresh: "Refresh",
    switch_device: "Switch device",
    close_other_apps_hint: "Close official or third-party earbud apps (e.g. OpenFreebuds) before connecting to avoid conflicts.",
    check_case_title: "Place both earbuds in case",
    left_earbud: "Left Earbud",
    right_earbud: "Right Earbud",
    in_case: "In case",
    put_back: "Put back!",
    checking: "Checking...",
    both_inside_demo: "Both earbuds are inside. (Click L or R card to test)",
    both_inside_ready: "Both earbuds are inside the open case. Click Next to upload!",
    put_both_back: "Put both earbuds back into the open case.",
    put_left_back: "Left earbud removed - put it back into the case!",
    put_right_back: "Right earbud removed - put it back into the case!",
    checking_case: "Checking if both earbuds are inside the open case...",
    flash_ready: "Keep the case open and click Upload",
    flash_uploading: "Uploading to case... Keep lid open",
    flash_done: "Done! Close & open the case to hear it",
    flash_btn: "Upload",
    flash_another: "Choose another",
    settings: "Settings",
    language: "Language",
    lang_auto: "Auto",
    lang_en: "English",
    lang_ru: "Russian",
    demo_mode: "Demo mode",
    demo_desc: "Test the flow without real earbuds",
    about: "About",
    about_desc: "Custom charging case opening sound uploader for supported HUAWEI FreeBuds.",
    supported_devices: "Supported devices",
    version: "Version",
    telegram: "Telegram",
    close: "Close",
    info_btn: "Info",
    info_title: "Important information",
    info_items: &[
        (
            "No bricking risk",
            "The app does not touch the bootloader, system partitions, or main earbud firmware. It only uploads a short audio clip into the dedicated case-opening sound slot using Huawei's standard protocol.",
        ),
        (
            "Everything stays stock",
            "ANC, codecs, touch controls, and official firmware updates continue to work normally. You can replace or revert the sound at any time.",
        ),
        (
            "Audio processing",
            "Your track is trimmed up to 6 seconds, converted to 16 kHz mono PCM (up to 187.5 KB), and tuned for the small case speaker with low-cut filtering and loudness leveling.",
        ),
        (
            "Upload conditions",
            "Both earbuds must remain inside the open charging case during transfer. Keep the lid open until the upload finishes.",
        ),
    ],
    check_updates: "Check",
    checking_updates: "Checking...",
    up_to_date: "Up to date",
    update_available: update_en,
    update_check_failed: "Could not check updates",
    update_dialog_title: "Update available",
    update_dialog_body: update_body_en,
    download: "Download",
    later: "Later",
};

pub const RU: DesktopStrings = DesktopStrings {
    step_of: step_ru,
    back: "Назад",
    next: "Далее",
    choose_sound: "Выбор звука",
    drop_audio_here: "Перетащите аудиофайл сюда",
    supported_formats: "или нажмите для выбора (MP3, WAV, OGG, FLAC, M4A)",
    drag_to_trim: "Тяните края для обрезки, рамку для сдвига",
    preview: "Слушать",
    stop: "Стоп",
    change_file: "Другой файл",
    connect_title: "Подключение наушников",
    connected_ready: "Соединение готово. Нажмите «Далее».",
    open_case_connect: "Откройте кейс с наушниками внутри и нажмите «Обновить».",
    no_freebuds: "FreeBuds не найдены",
    pair_first: "Подключите наушники в настройках Bluetooth и нажмите «Обновить».",
    refresh: "Обновить",
    switch_device: "Сменить",
    close_other_apps_hint: "Перед подключением закройте официальные и сторонние приложения для наушников (например, OpenFreebuds), чтобы избежать конфликта.",
    check_case_title: "Положите оба наушника в кейс",
    left_earbud: "Левый",
    right_earbud: "Правый",
    in_case: "В кейсе",
    put_back: "Верните в кейс!",
    checking: "Проверка...",
    both_inside_demo: "Оба наушника внутри. (Клик по L или R для теста)",
    both_inside_ready: "Оба наушника в открытом кейсе. Можно загружать!",
    put_both_back: "Верните оба наушника в открытый кейс.",
    put_left_back: "Левый наушник вынут — верните его в кейс!",
    put_right_back: "Правый наушник вынут — верните его в кейс!",
    checking_case: "Проверяем наличие обоих наушников в кейсе...",
    flash_ready: "Держите кейс открытым и нажмите «Загрузить»",
    flash_uploading: "Загрузка в кейс... Не закрывайте крышку",
    flash_done: "Готово! Закройте и откройте кейс",
    flash_btn: "Загрузить",
    flash_another: "Выбрать другой звук",
    settings: "Настройки",
    language: "Язык",
    lang_auto: "Авто",
    lang_en: "English",
    lang_ru: "Русский",
    demo_mode: "Демо-режим",
    demo_desc: "Проверка интерфейса без реальных наушников",
    about: "О приложении",
    about_desc: "Загрузка своего звука открытия кейса для поддерживаемых наушников HUAWEI FreeBuds.",
    supported_devices: "Поддерживаемые устройства",
    version: "Версия",
    telegram: "Telegram",
    close: "Закрыть",
    info_btn: "Инфо",
    info_title: "Важная информация",
    info_items: &[
        (
            "Никакого риска кирпича",
            "Приложение не перепрошивает загрузчик и не затрагивает основную прошивку наушников. Оно лишь записывает короткий аудиофайл в штатный слот звука открытия кейса по стандартному протоколу Huawei.",
        ),
        (
            "Всё остаётся стоковым",
            "Шумоподавление, кодеки, жесты и официальные обновления прошивки продолжают работать как обычно. Звук можно в любой момент перезаписать на другой.",
        ),
        (
            "Обработка звука",
            "Трек обрезается до 6 секунд, переводится в 16 kHz моно PCM (до 187.5 КБ) и адаптируется под динамик кейса — срезаются лишние низы и выравнивается громкость.",
        ),
        (
            "Условия загрузки",
            "Во время записи оба наушника должны лежать в открытом кейсе. Не закрывайте крышку до завершения загрузки.",
        ),
    ],
    check_updates: "Проверить",
    checking_updates: "Проверка...",
    up_to_date: "Последняя версия",
    update_available: update_ru,
    update_check_failed: "Не удалось проверить",
    update_dialog_title: "Доступно обновление",
    update_dialog_body: update_body_ru,
    download: "Скачать",
    later: "Позже",
};

pub fn strings_for(lang: AppLang) -> &'static DesktopStrings {
    match lang {
        AppLang::En => &EN,
        AppLang::Ru => &RU,
        AppLang::System => &RU,
    }
}
