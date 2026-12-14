# Google Play: podklady a postup vydání

Vše pro listing Lampyris na Google Play (telefon i hodinky Wear OS). Požadavky Google Play jsou ověřené
k 2026-12-14 na oficiálních stránkách (odkazy u jednotlivých bodů); Play Console se mění, takže před prvním vydáním je
projdi znovu.

## Obsah

| Cesta | Co to je |
|---|---|
| `ic_launcher_playstore_512.png`, `feature_graphic_1024x500.png`, `splash_icon_1080.png` | zdrojová grafika z design bundlu (z ní čte i web lampyris.app, `tools/Images.java`) |
| `metadata/android/<locale>/` | listing pro `en-US` (výchozí jazyk) a `cs-CZ` ve struktuře `fastlane supply` |
| `…/title.txt`, `short_description.txt`, `full_description.txt` | název (max. 30 znaků), krátký popis (80) a plný popis (4000) |
| `…/changelogs/default.txt` | poznámky k vydání (max. 500 znaků) |
| `…/images/icon.png` | ikona 512 × 512, 32bitové PNG (Play chce alfa kanál; ikona je plná, rohy maskuje Play) |
| `…/images/featureGraphic.png` | 1024 × 500, 24bitové PNG bez alfy, slogan v jazyce listingu |
| `…/images/phoneScreenshots/1–8.png` | 1080 × 1920 (9 : 16, podmínka pro doporučování v Play), popisek nad snímkem v rámečku telefonu |
| `…/images/wearScreenshots/1–6.png` | 454 × 454, jen obrazovka hodinek: Play u Wear OS zakazuje rámeček, masku, průhlednost i popisky |
| `tools/store_assets.py` | generátor veškeré grafiky a náhledů dlaždic hodinek |
| `source/watch/<lang>/` | surové snímky z emulátoru hodinek (mimo git) |

Feature graphic z design bundlu měla podtitul „Firefly III on Android“. To působí jako oficiální aplikace a pravidla
Play o napodobování identity to zakazují, proto ho generátor nahrazuje sloganem „Your finances, your server“ /
„Vaše finance, váš server“. Firefly III je jen v textech, vždy s upozorněním, že jde o neoficiálního klienta.

## Přegenerování grafiky

```bash
python playstore/tools/store_assets.py
```

Potřebuje Python 3.10+ s Pillow. Vstupy:

- snímky telefonu z `source/screens/<lang>/` webového projektu (1080 × 2400, Demo režim, tmavý motiv; stejné
  snímky jako galerie webu, jejich stav vede `APP_SYNC.md` webu),
- snímky hodinek z `playstore/source/watch/<lang>/` (emulátor `Wear_OS_Large_Round_API_36`, debug build, ukázková
  data `DEBUG_SNAPSHOT --es variant ready`). Snímek transakcí a plateb chybí záměrně: ukázková data hodinek obsahují
  skutečné značky (Albert, Netflix, Spotify),
- písmo Inter z `www/fonts/` webu.

Generátor zapisuje i náhledy dlaždic hodinek `wear/src/main/res/drawable[-cs]-nodpi/tile_preview_*.png`
(400 × 400, kulatý displej na černé, požadavek kvality Wear OS WO-V10). Hranatou variantu, kterou chce lint
`SquareAndRoundTilePreviews`, nemají: snímek z kulatého emulátoru by byl stejný, proto je kontrola v manifestu
vypnutá.

## Postup v Play Console

### 1. Účet a testování

- Osobní vývojářský účet založený po 13. 11. 2023 musí před produkcí projít **uzavřeným testováním s alespoň
  12 testery, kteří jsou přihlášení nepřetržitě 14 dní**
  ([answer/14151465](https://support.google.com/googleplay/android-developer/answer/14151465)).
- AI funkce se prodávají jako jednorázový produkt, takže je potřeba platební profil obchodníka (viz bod 5).

### 2. Podpis aplikace: vlastní klíč (rozhodnuto 2026-12-14)

Play App Signing je u nových aplikací povinný. Play podepisuje aplikaci **stávajícím release klíčem** (stejným jako
APK na GitHubu). Verze z Play a z GitHubu se pak dají instalovat přes sebe a telefon i hodinky mají stejný podpis,
který Data Layer vyžaduje.

Klíč z `app/keystore.properties` požadavky splňuje: Play chce RSA 2048 bitů a víc, klíč je RSA 4096 bitů s
certifikátem platným do 28. 4. 2054. SHA-256 otisk certifikátu (veřejný, je v každém APK):

```
FD:68:9F:30:67:E2:26:6F:6B:C7:78:48:B5:FF:14:E6:A5:1E:6C:AE:63:27:1D:DE:C4:2B:62:54:4E:3C:7B:FF
```

Postup ([answer/9842756](https://support.google.com/googleplay/android-developer/answer/9842756)):

1. Nová aplikace dostane automaticky klíč od Googlu. Změň ho **hned po založení aplikace, ještě před prvním vydáním
   pro testery**. Klíč jde změnit jen do vydání v otevřeném testování nebo v produkci. Testerům, kteří by mezitím
   instalovali build podepsaný klíčem Googlu, by aktualizace selhala.
2. Otevři stránku Play app signing: Protected with Play → Play Store protection → Manage Play app signing. Tam
   klikni na **Change key** a vyber **Provide a copy of your app signing key**.
3. Play Console nabídne nástroj PEPK, šifrovací klíč Googlu a přesný příkaz. Spusť ho na keystore z
   `app/keystore.properties` (alias je tamtéž). Hesla zadáváš jen do PEPK, nikam jinam. Nahraj soubor, který PEPK
   vytvoří.
4. Nahrávací klíč (upload key): Google doporučuje mít ho jiný než podpisový. Release klíč ale stejně musí zůstat na
   tomto PC kvůli APK pro GitHub, takže samostatný nahrávací klíč tu chrání málo. Nejjednodušší je nahrávat AAB
   podepsané stejným klíčem. Kdyby Play Console trvala na jiném, vytvoř nový klíč (`keytool -genkeypair -keyalg RSA
   -keysize 4096 -alias upload -keystore upload-keystore.jks`). Pak je potřeba přepínač v Gradlu, který jím podepíše
   jen AAB.
5. Kontrola: stránka Play app signing musí u „App signing key certificate“ ukazovat otisk SHA-256 výše.

Google od roku 2026 u nových aplikací zapíná hybridní „quantum-ready“ podpis (klasický klíč a ML-DSA). Nápověda ho
popisuje jen u klíčů od Googlu. Jestli se zapne i s vlastním klíčem a jak se pak chová Android 17, se ověřit
nepodařilo. Po prvním interním vydání proto na Galaxy S24 a hodinkách vyzkoušej:

- instalaci verze z Play přes APK z GitHubu a obráceně,
- že hodinky z Play dostávají data z telefonu (Data Layer).

Nákup AI v APK z GitHubu: aplikace počítá s tím, že ho Google Play kopii z GitHubu neprodá (ukáže „Jen ve verzi
z Google Play“, tak to popisují i CHANGELOG a README). S vlastním klíčem má ale APK z GitHubu stejný podpis jako verze
z Play, takže ho Play odmítnout nemusí. Ověřit se to nepodařilo. Licenční tester koupit může v každé kopii se stejným
balíčkem, proto to po prvním vydání vyzkoušej z účtu, který licenčním testerem není, a nákup pak vrať v Order
management. Kdyby nákup prošel, uživatelům to nevadí, jen je potřeba opravit text v CHANGELOG a README.

### 3. Buildy

```bash
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
./gradlew :app:testDebugUnitTest :wear:testDebugUnitTest :app:bundleRelease :wear:bundleRelease
```

- Telefon: `app/build/outputs/bundle/release/app-release.aab` (versionCode N).
- Hodinky: `wear/build/outputs/bundle/release/wear-release.aab` (versionCode 1 000 000 + N, Play chce jedinečný kód
  napříč form faktory).
- Obojí se stejným balíčkem `cz.vymak.lampyris`. Hodinky cílí na API 36 (Play chce u Wear OS od 31. 8. 2026 API 35+),
  telefon na API 37 (Play chce API 36+). Bez nativních knihoven, takže požadavek 64 bitů je splněný.

### 4. Vydání

1. **Create app:** název „Lampyris“, výchozí jazyk English (United States), App, Free.
2. **Interní testování** s telefonním AAB: rychlá kontrola instalace a podpisu. Po tomto nahrání jde založit
   produkt `ai_features` (bod 5) a vyzkoušet nákup.
3. **Uzavřené testování** s telefonním AAB, 12+ testerů na 14 dní. Testery přidej i mezi licenční testery, jinak by
   za AI platili skutečně.
4. **Hodinky:** Test and release → Advanced settings → Form factors → Add form factor → Wear OS. Jde to, až když je
   v uzavřeném testování vydání. Hodinkové AAB patří do vyhrazené stopy Wear OS
   ([answer/13295490](https://support.google.com/googleplay/android-developer/answer/13295490)). Kontrola Wear OS má
   vlastní stav (Pending / Approved / Not approved). Pozor: zamítnutý artefakt pro hodinky blokuje i zveřejnění změn
   listingu telefonu.
5. Po 14 dnech požádej o přístup do produkce.

### 5. Placené AI funkce (jednorázový produkt `ai_features`)

AI funkce odemyká jednorázový nákup přes Google Play Billing (`billing/`, podrobnosti v `docs/ARCHITECTURE.md`).
V aplikaci není žádný odemykací kód. Postup podle nápovědy Play ověřený 2026-12-14
([answer/1153481](https://support.google.com/googleplay/android-developer/answer/1153481),
[answer/16430488](https://support.google.com/googleplay/android-developer/answer/16430488),
[getting-ready](https://developer.android.com/google/play/billing/getting-ready)):

1. **Platební profil:** Settings → Payments profile → Create payments profile. Zadáš právní jméno, adresu a bankovní
   účet ve stejné zemi, jako je profil. Bez profilu nejde nic prodávat. DPH při prodeji spotřebitelům v EU počítá a
   odvádí Google a ceny pro Česko se zadávají včetně DPH
   ([answer/138000](https://support.google.com/googleplay/android-developer/answer/138000)). Zdanění tvého příjmu
   z prodeje v ČR nápověda Play neřeší.
2. **Build:** produkty jdou založit, až když je v některé stopě (stačí interní testování) build s knihovnou Google
   Play Billing. Telefonní AAB ji má, oprávnění `com.android.vending.BILLING` přidává knihovna.
3. **Produkt:** Monetize with Play → Products → One-time products → Create one-time product.
   - **Product ID:** `ai_features`. Musí odpovídat `AI_PRODUCT_ID` v `billing/AiUnlockRules.kt`. ID nejde změnit
     ani znovu použít, ani po smazání produktu.
   - **Name a Description** anglicky i česky, například „AI features“ / „AI funkce“ a „Receipt scanning, sentence and
     voice entry, rule suggestions and the AI chat. Runs on your own Google AI Studio key.“ / „Čtení účtenek, zadání
     větou i hlasem, návrhy pravidel a chat s AI. Běží na vašem vlastním klíči Google AI Studio.“
   - **Purchase option:** typ **Buy**, bez „Quantities and limits“. Aplikace nákup jen potvrdí (acknowledge) a
     nespotřebuje ho, takže zůstane trvale.
   - **Cena:** zadej cenu v Kč, ostatní země Play přepočte. Zkontroluj je v Set prices.
   - **Activate.** Neaktivní produkt Play neprodává a aplikace pak ukáže „Jen ve verzi z Google Play“.
4. **Licenční testeři:** Settings → License testing (Play apps settings → Monetization settings), seznam e-mailů nebo
   Google Group ([answer/6062777](https://support.google.com/googleplay/android-developer/answer/6062777)). Licenční
   testeři kupují testovací kartou bez platby a koupit můžou i v kopii nainstalované mimo Play. Tvůj vývojářský
   účet je licenčním testerem vždy. Ostatní testeři v testovacích stopách platí skutečně.
5. **Promo kódy:** Monetize with Play → Promo codes → Create promo code, typ One-time use codes pro `ai_features`.
   Limit je 500 kódů za čtvrtletí a nevyužité kódy propadají
   ([answer/6321495](https://support.google.com/googleplay/android-developer/answer/6321495)). Kód jde uplatnit
   v Obchodě Play; aplikace odemčení zjistí, až se do ní uživatel vrátí.
6. **Kontrola po interním vydání** na Galaxy S24: nákup testovací kartou odemkne AI, po přeinstalaci se odemčení
   vrátí. Nabídka AI po připojení k serveru se ukáže jen jednou.

### 6. Store listing

- **Main store listing** (en-US) + **přidat překlad** cs-CZ: texty a grafika z `metadata/android/<locale>/`.
- Wear OS snímky se nahrávají v sekci Wear OS téhož listingu. Snímky tabletů jsou volitelné; Lampyris je nemá.
- **Kategorie:** Finance. **E-mail:** info@vymak.cz (stejný jako na webu). **Web:** https://www.lampyris.app.
- **Název:** `Lampyris: Personal Finance` / `Lampyris: osobní finance`. Název typu „Lampyris for Firefly III“ by
  pomohl vyhledávání, ale pravidla Play popisné použití cizí značky v názvu výslovně neřeší, takže je riskantnější.
  „Firefly III“ je proto v krátkém i plném popisu (Play je prohledává).

### 7. App content (formuláře)

- **Privacy policy:** https://www.lampyris.app/en/privacy (anglický překlad odkazuje na závaznou českou verzi). Před
  odesláním ke kontrole musí zásady na webu zmínit nákup přes Google Play; to po vydání sladí
  `/lampyris-web-content-check`.
- **Ads:** No.
- **App access:** All or some functionality is restricted → pokyny níže (musí být anglicky). Demo režim Play výslovně
  nezmiňuje; kdyby recenzenti nestačili, je potřeba testovací Firefly III dostupný z internetu (server v LAN
  nedosáhnou).

  > Lampyris is a client for a self-hosted Firefly III server (https://www.firefly-iii.org), so it has no accounts or
  > backend of its own. To review every feature without a server, tap "Try the demo" on the first screen: Demo mode
  > uses built-in sample data kept only in memory, and all screens work. The Wear OS app needs the phone app and gets
  > its data from it: install both, open the phone app in Demo mode, then open the watch app (it shows the demo
  > figures within a minute, or tap Refresh). The optional AI features (receipt scanning, sentence and voice entry,
  > rule suggestions, AI chat) are unlocked by a one-time in-app purchase in Settings → Artificial intelligence (also
  > in Demo mode) and then need the user's own Google AI Studio API key.

- **Content rating (IARC):** kategorie „All other app types“; bez násilí, sexu, vulgarit, drog, hazardu a
  komunikace mezi uživateli, nesdílí polohu. Na digitální nákupy odpověz Ano (placené AI funkce).
- **Target audience:** 18+ (podmínky Gemini API vyžadují 18 let; finanční aplikace). Aplikace necílí na děti.
- **News app:** No. **Health:** No. **Government:** No.
- **Financial features:** „My app doesn't provide any financial features“. Lampyris vede evidenci na serveru
  uživatele, nepohybuje penězi a nenabízí finanční produkt. Formulář nemá kategorii pro rozpočty nebo evidenci výdajů;
  druhá možnost je Support services → Other.
- **Oprávnění:** dnes není potřeba žádná deklarace. `ACCESS_LOCAL_NETWORK` bude u aplikací s targetSdk 37+ vyžadovat
  deklaraci **od 25. 8. 2027**. Zdůvodnění: uživatel zadává adresu vlastního serveru v LAN, systémový výběr zařízení
  na to nestačí
  ([answer/16909972](https://support.google.com/googleplay/android-developer/answer/16909972)).
- **Čtení oznámení:** deklaraci v Play Console nevyžaduje. Platí obecné pravidlo zřetelného upozornění přímo
  v aplikaci, které Nastavení → Platby z oznámení splňuje (aplikace čte jen vybrané aplikace a nic neodesílá).
- **Smazání účtu:** neplatí, aplikace účty nevytváří.

### 8. Data safety

Definice Play: „collect“ je jakýkoli přenos dat z telefonu, „share“ je předání třetí straně
([answer/10787469](https://support.google.com/googleplay/android-developer/answer/10787469)). Výjimku pro vlastní
server uživatele Play nemá, proto doporučuji konzervativní vyplnění:

- **Collects data:** Yes. **Shares data:** No. Přenos do Gemini je akce zahájená uživatelem pod jeho klíčem, na což
  se vztahuje výjimka ze sdílení. Server Firefly III je uživatelův.
- **Financial info → Other financial info:** collected, required, App functionality (transakce, zůstatky a rozpočty
  mezi telefonem a serverem uživatele; s AI také do Google Gemini).
- **Photos and videos → Photos:** collected, optional, App functionality (účtenky a přílohy na server; s AI do
  Gemini).
- **Files and docs:** collected, optional, App functionality (přílohy, PDF faktury, export CSV).
- **App activity → Other user-generated content:** collected, optional, App functionality (otázky v AI chatu, věta
  pro zadání transakce).
- **Encrypted in transit:** No. Aplikace povoluje `http://` k serveru v domácí síti; Gemini i Data Layer šifrují.
- **Deletion:** data má uživatel na svém serveru a maže je tam; odhlášení smaže vše z telefonu. Vývojář nic
  neuchovává.
- **Neuvádí se:** čtení oznámení (zpracování jen v telefonu), synchronizace hodinek přes Data Layer (end-to-end
  šifrovaná, mezi zařízeními uživatele).
- **Nákup AI (Financial info → Purchase history):** neuvádí se. Platbu vybírá Google Play a na platební službu,
  jejíž údaje aplikace nevidí, se vztahuje výjimka. Aplikace jen v telefonu zjistí, že nákup existuje, potvrdí ho přes
  Google Play a uloží si příznak; vývojáři nic nechodí. Data zpracovaná jen v telefonu se neuvádějí. Nápověda
  výslovně neříká, jestli se historie nákupů z Google Play Billing uvádí, takže jde o výklad. Kdyby se někdy nákup
  ověřoval na serveru vývojáře, je potřeba Purchase history uvést.

Druhá možnost, „No data collected“, se opírá o FAQ Play k vlastnímu cloudovému úložišti uživatele. To ale platí jen
tam, kde aplikace data nikdy nezpracovává, a Lampyris je zobrazuje, takže je to riskantnější výklad.

### 9. Kontrola kvality Wear OS (časté důvody zamítnutí)

- [x] Snímky z hodinek 1 : 1, min. 384 px, bez rámečku, masky a popisků; mezi nimi snímek dlaždice.
- [x] Popis zmiňuje Wear OS, dlaždice a komplikace (WO-G2).
- [x] Černé pozadí aplikace i dlaždic, kulaté rozvržení, úvodní obrazovka s ikonou na černé.
- [x] Náhledy dlaždic 400 × 400 (WO-V10), lokalizované.
- [x] Stejný balíček a podpisový klíč jako telefon (WO-G7). Hodinky se nepřihlašují, data dostávají z telefonu.
- [ ] Hodinky bez telefonní aplikace jen vyzvou k otevření Lampyris v telefonu. Dokumentace u ne-standalone aplikací
  doporučuje nabídnout instalaci telefonní aplikace (CapabilityClient + RemoteActivityHelper); není to povinné.
- [ ] Ověřit na skutečných hodinkách build z Play (stopa Wear OS) se stejně podepsaným telefonem.
