# CLAUDE.md – Lampyris (Android klient pro Firefly III)

Nativní aplikace pro Android (Kotlin, Jetpack Compose, Material 3), která se připojuje k vlastnímu serveru
**Firefly III** přes REST API v1 (ověřeno proti v6.7.15, změny API do v6.7.25 prověřené). Zobrazuje zůstatky,
grafy, transakce, rozpočty, kategorie, pokladničky a předplatné a umí zapisovat, upravovat a mazat transakce. Má
i offline režim **Demo** s ukázkovými daty a režim **bez serveru**, který drží vlastní data uživatele zašifrovaná jen
v telefonu (`data/local`, viz „Offline mode“ v `docs/ARCHITECTURE.md`).

Uživatel komunikuje česky, takže odpovídej česky. Kód, identifikátory a komentáře piš anglicky. Texty UI jsou
dvojjazyčné: anglicky v `app/src/main/res/values/strings_*.xml` (výchozí) a česky v `values-cs/strings_*.xml`
(každá oblast má vlastní soubor a prefix). Každý nový text patří do obou jazyků se stejnými zástupnými znaky (hlídá
`TranslationsTest`). Kód bez Contextu bere jazyk a texty z `AppTexts` (`i18n/`).

## Klíčové dokumenty (čti před prací)
- `docs/ARCHITECTURE.md` – stack a verze, balíčky, konvence, přesné signatury obrazovek. **Zdroj pravdy.**
- `docs/API_NOTES.md` – ověřené detaily Firefly III API (cesty, parametry, tvary JSON, záludnosti).
- `README.md` (anglicky, hlavní) a `README.cs.md` (česky) – popis pro lidi (funkce, instalace, připojení k serveru). Při změně uprav obě verze.
- `CONTRIBUTING.md` – podmínky přispívání (výjimka z licence pro pull requesty, licencování příspěvků) a konvence pro přispěvatele.
- `CLA.md` – smlouva o příspěvcích, podepisuje se přes cla-assistant.io (Gist se stejným textem + soubor `metadata` z `.github/cla/metadata`). Při změně CLA zvyš verzi a aktualizuj i Gist.

## Příkazy (Git Bash)
```bash
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"   # JBR, nutné pro Gradle 9.8
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
# Volitelně: parsování skutečných odpovědí API (soukromá data, mimo git):
FIREFLY_SAMPLES_DIR=/cesta/k/json ./gradlew :app:testDebugUnitTest --tests '*SampleResponses*'
# Baseline Profile znovu vygenerovat JEN na emulátoru (na telefonu by přepsal nainstalovanou aplikaci):
ANDROID_SERIAL=emulator-5554 ./gradlew :app:generateBaselineProfile
# Testy na zařízení (SQLite, Keystore) JEN na emulátoru: Gradle po nich aplikaci odinstaluje i s jejími daty:
ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest
# Integrační testy ZÁPISU proti TESTOVACÍMU uživateli (test-server.env v kořeni, mimo git):
FIREFLY_LIVE_TESTS=1 ./gradlew :app:testDebugUnitTest --tests '*LiveServerWriteTest*'
# Srovnání offline režimu se serverem (stejné kroky na obou, stejná čísla; časové pásmo serveru):
TZ=Europe/Prague FIREFLY_LIVE_TESTS=1 ./gradlew :app:testDebugUnitTest --tests '*LiveServerParityTest*'
```
- `LiveServerWriteTest` a `LiveServerParityTest` odmítnou běžet pod vlastníkem instance (`role = owner`) nebo na účtu s více než 200
  transakcemi (výjimka jen `FIREFLY_TEST_ALLOW_OWNER=yes` pro samostatnou testovací instanci) a po sobě uklidí.
  `LiveServerParityTest` navíc chce uživatele, který kromě účtů nic nemá.
- Emulátor: AVD `Medium_Phone_API_37.0`, spouštěj na pozadí. Debug build má `applicationId` `cz.vymak.lampyris.debug`.

## Pravidla
- Proti živé instanci Firefly III smíš dělat jen čtení (GET). Zápis (POST/PUT/DELETE) jen se souhlasem uživatele.
- Personal Access Token nikdy nevypisuj, neloguj ani neukládej do repozitáře. V aplikaci je šifrovaný klíčem
  z Android Keystore.
- Částky jsou vždy `BigDecimal`, formátují se jen přes `ui/format`.
- Lampyris Plus (AI a podrobnosti výhledu, hlídače plateb, rezervy, roku v číslech, měsíčního srovnání a kalendáře
  výdajů) odemyká jednorázový nákup na Google Play (`billing/`, produkt `ai_features`, návrh v `docs/PLUS_NOTES.md`, detaily v `docs/ARCHITECTURE.md`). Žádný tajný ani vývojářský kód do aplikace nepatří (Google Play zakazuje skryté funkce);
  vývojář a testeři odemykají jako licenční testeři nebo promo kódem. Debug build nákup jen simuluje.
