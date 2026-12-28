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
| `…/changelogs/<versionCode na Play>.txt` | poznámky k vydání (max. 500 znaků); `default.txt` patřil k prvnímu vydání, `20.txt` je připravený k prvnímu vydání s Plus, `16.txt` (0.13.0) se nevydal |
| `…/images/icon.png` | ikona 512 × 512, 32bitové PNG (Play chce alfa kanál; ikona je plná, rohy maskuje Play) |
| `…/images/featureGraphic.png` | 1024 × 500, 24bitové PNG bez alfy, slogan v jazyce listingu |
| `…/images/phoneScreenshots/1–8.png` | 1080 × 1920 (9 : 16, podmínka pro doporučování v Play), popisek nad snímkem v rámečku telefonu |
| `…/images/wearScreenshots/1–6.png` | 454 × 454, jen obrazovka hodinek: Play u Wear OS zakazuje rámeček, masku, průhlednost i popisky |
| `tools/store_assets.py` | generátor veškeré grafiky a náhledů dlaždic hodinek |
| `source/watch/<lang>/` | surové snímky z emulátoru hodinek (mimo git) |

Feature graphic z design bundlu měla podtitul „Firefly III on Android“. To působí jako oficiální aplikace a pravidla
Play o napodobování identity to zakazují, proto ho generátor nahrazuje sloganem aplikace „Your finances in your pocket“ /
„Vaše finance v kapse“ a řádkem, který platí s Firefly III i bez něj. Firefly III je jen v textech, vždy s upozorněním, že jde o neoficiálního klienta.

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

Stav k 2026-12-23: veřejná verze je 11 (0.9.1, jen telefon), produkt `ai_features` je aktivní a prodává jen AI. Verze 0.13.0
(telefon 16, hodinky 1000016) čekala od 2026-12-22 na kontrolu a 2026-12-23 byla stažená; půjde rovnou 0.20.0 (bod 5, krok 0).
Čísla 16 a 1000016 už použít nejde. Play Console je v češtině, proto jsou názvy v menu níže česky.

### 1. Účet a testování

- Lampyris je pod **účtem organizace**. Uzavřené testování s alespoň 12 testery, kteří jsou přihlášení nepřetržitě
  14 dní, je povinné jen u osobních účtů založených po 13. 11. 2023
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
2. Ochrana od Google Play → Podepisování aplikací → **Změnit klíč**, potvrdit a vybrat **Exportovat a nahrát klíč
   z repozitáře klíčů Java**.
3. Stáhni **veřejný šifrovací klíč** a **nástroj PEPK** a spusť PEPK na keystore z `app/keystore.properties`. Hesla
   zadáváš jen do PEPK, nikam jinam:

   ```powershell
   & "C:\Program Files\Android\Android Studio\jbr\bin\java.exe" -jar "$env:USERPROFILE\Downloads\pepk.jar" --keystore="C:\Users\vymet\keys\lampyris-release.jks" --alias=lampyris --output="C:\Users\vymet\keys\lampyris-play-signing.zip" --include-cert --rsa-aes-encryption --encryption-key-path="$env:USERPROFILE\Downloads\encryption_public_key.pem"
   ```

   Pak **Nahrát vygenerovaný soubor ZIP** a **Uložit**.
4. Nahrávací klíč: volitelný nový klíč pro nahrávání jsme přeskočili. Play vzal jako klíč pro nahrávání stejný
   certifikát a AAB podepsané release klíčem přijal. Samostatný nahrávací klíč by tu chránil málo, protože release
   klíč musí zůstat na tomto PC kvůli APK pro GitHub.
5. Kontrola: JSON Digital Asset Links na stránce Podepisování aplikací ukazuje otisk SHA-256 výše. Hotovo
   2026-12-14.

Klíč, který Play aplikaci vygeneroval při založení, byl „Připraveno na kvantové počítače (beta)“ (klasický klíč a
ML-DSA). S vlastním klíčem je podpis jen klasický. Po prvním interním vydání na Galaxy S24 a hodinkách vyzkoušej:

- instalaci verze z Play přes APK z GitHubu a obráceně,
- že hodinky z Play dostávají data z telefonu (Data Layer).

Nákup Plus v APK z GitHubu: aplikace počítá s oběma možnostmi. Když ho Google Play kopii z GitHubu neprodá, odkáže na
verzi z Google Play, a tak to popisuje i README. S vlastním klíčem má APK z GitHubu stejný podpis jako verze z Play, takže
ho Play odmítnout nemusí. Ověřit se to nepodařilo. Licenční tester koupit může v každé kopii se stejným
balíčkem, proto to po prvním vydání vyzkoušej z účtu, který licenčním testerem není, a nákup pak vrať v Order
management. Výsledek zapiš do `docs/ARCHITECTURE.md`.

### 3. Buildy

```bash
export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"
./gradlew :app:testDebugUnitTest :wear:testDebugUnitTest :app:bundleRelease :wear:bundleRelease -Plampyris.play
```

- Když se pro stejnou verzi sestavují znovu jen hodinky (Play vezme každý versionCode jednou), zvyš `watchRebuilds` ve
  `wear/build.gradle.kts`; s dalším versionCode telefonu ho vrať na 0.
- `-Plampyris.play` zvýší versionCode o 1 proti APK pro GitHub, aby se verze z Play nainstalovala přes něj. Bez něj by
  Obchod Play nabídl jen „Otevřít“. Další vydání proto zvyšuje versionCode v `app/build.gradle.kts` o 2.
- Telefon: `app/build/outputs/bundle/release/app-release.aab` (versionCode N).
- Hodinky: `wear/build/outputs/bundle/release/wear-release.aab` (versionCode 1 000 000 + N, Play chce jedinečný kód
  napříč form faktory).
- Obojí se stejným balíčkem `cz.vymak.lampyris`. Hodinky cílí na API 36 (Play chce u Wear OS od 31. 8. 2026 API 35+),
  telefon na API 37 (Play chce API 36+). Nativní knihovny jsou jen z AndroidX (`libandroidx.graphics.path.so`,
  `libdatastore_shared_counter.so`) pro všechny 4 architektury včetně 64bitových, takže požadavek 64 bitů je
  splněný. Upozornění Play na chybějící ladicí symboly nativního kódu se týká jich a dá se ignorovat.

### 4. Vydání

1. **Vytvořit aplikaci:** název „Lampyris: Personal Finance“ (stejný jako `title.txt`), název balíčku
   `cz.vymak.lampyris` (formulář ho chce rovnou a ověří dostupnost), Angličtina (Spojené státy), Aplikace, Za 0 Kč.
   **Automatická ochrana** (kontrola instalačního programu, kterou Play vkládá do svých buildů): doporučeno vypnout.
   Výzva ke stažení z Google Play by obtěžovala uživatele Aurora Store, nákup AI ji nepotřebuje a zapnout jde později
   v Ochrana od Google Play. APK z GitHubu se netýká. Hotovo 2026-12-14.
2. **Interní testování** s telefonním AAB, testeři ze seznamu e-mailů „Interní“ (vývojářský účet). Hotovo 2026-12-14
   (10 (0.9.0)), další vydání 11 (0.9.1) téhož dne. Po prvním vydání šel založit produkt `ai_features` (bod 5).
   Nové vydání: Vytvořit nové vydání → Nahrát AAB (soubor nad ~10 MB nahraj ručně) → název „N (X.Y.Z)“ → poznámky
   ve značkách `<en-US>` a `<cs-CZ>` → Další → Uložit a publikovat. Upozornění na chybějící ladicí symboly
   nativního kódu vydání neblokuje.
3. **Uzavřené testování** s telefonním AAB, pro účet organizace nepovinné. Testery přidej i mezi licenční testery,
   jinak by za AI platili skutečně.
4. **Hodinky:** Test and release → Advanced settings → Form factors → Add form factor → Wear OS. Jde to, až když je
   v uzavřeném testování vydání. Hodinkové AAB patří do vyhrazené stopy Wear OS
   ([answer/13295490](https://support.google.com/googleplay/android-developer/answer/13295490)). Kontrola Wear OS má
   vlastní stav (Pending / Approved / Not approved). Pozor: zamítnutý artefakt pro hodinky blokuje i zveřejnění změn
   listingu telefonu.
   Hotovo 2026-12-21: Wear OS byl v Typ zařízení už přidaný, ale s nesplněnými úkoly. Doplněné snímky hodinek v en-US
   i cs-CZ (české nahrané jako `cs-wear-1–6.png`, aby se v knihovně podkladů nepletly s anglickými), interní
   testování „Pouze Wear OS“ s vydáním 1000016 (0.13.0) pro seznam „Interní“ a přihlášení k distribuci Wear OS
   (bez zvláštního souhlasu se zásadami, jen potvrzovací dialog). Produkční vydání 1000016 ve stopě „Produkce
   (Wear OS)“ odešlo ke kontrole 2026-12-22 spolu s telefonním vydáním 16 (do té doby odeslání padalo na „Precondition
   check failed“, vyřešilo se samo čekáním). Země se dědí z telefonu (169).
5. **Produkce:** telefonní AAB a po schválení Wear OS i hodinkové AAB. 2026-12-14 připravené vydání 11 (0.9.1) jen pro
   telefon (AAB z knihovny, poznámky z `changelogs/default.txt` bez řádku o hodinkách) ve 169 zemích: všechny země
   Google Play, kde funguje Gemini API ([seznam](https://aistudio.google.com/docs/available-regions)), tedy bez
   Běloruska, Číny, Hongkongu, Íránu, Kuby, Macaa, Myanmaru, Ruska a „Zbytku světa“ (koupená AI by tam nefungovala).
   Při přidání nové země do Play ověř, že je na seznamu Gemini API. Řízené publikování je vypnuté: po schválení se
   vydání spustí samo. Odeslání ke kontrole: Přehled publikování → Odeslat změny ke kontrole (odesláno 2026-12-14,
   12 změn: vydání, země, oba záznamy v obchodě, Obsah aplikace a kategorie; nejdřív rychlé kontroly, pak kontrola).
   Správa účtu → Obchody s aplikacemi třetích stran: bez volby Google v USA zveřejňuje záznamy aplikací i v cizích
   obchodech (soudní příkaz, od 22. 7. 2026); rozhoduje vývojář.

### 5. Lampyris Plus (jednorázový produkt `ai_features`)

Lampyris Plus odemyká jednorázový nákup přes Google Play Billing (`billing/`, podrobnosti v `docs/ARCHITECTURE.md`,
návrh v `docs/PLUS_NOTES.md`). Do verze 0.14.0 odemykal stejný produkt jen AI funkce.

**Postup vydání verze s Plus.** Pořadí je důležité: dokud je na Play starší verze, produkt prodává jen AI, a dokud web
a zásady nemluví o Plus, nemá se verze posílat ke kontrole.

0. **Stáhnout 0.13.0 z kontroly** (hotovo 2026-12-23): vydala by zdarma celé Měsíční srovnání, které 0.20.0 zase zčásti
   zamkne. Přehled publikování → Odstranit změny (jde to jen se všemi najednou, vrátí se mezi neodeslané). Potom u vydání telefonu 16 i hodinek 1000016 Zahodit
   vydání; dokud tam jsou, nové vydání nejde vytvořit
   ([answer/9859348](https://support.google.com/googleplay/android-developer/answer/9859348)). Google může i odebrané změny
   ještě zkontrolovat ([answer/9859654](https://support.google.com/googleplay/android-developer/answer/9859654)). Mezi neodeslanými
   změnami zůstaly snímky hodinek (cs, en), typ zařízení Wear OS a jeho vyhrazený kanál: odešlou se s 0.20.0.
1. **Web a zásady ochrany soukromí** (`/lampyris-web-content-check`): u šesti funkcí uvést, co je v Plus, a v zásadách
   nákup přes Google Play. Hotovo a nasazené 2026-12-23 (image `2026.12.23.2`).
2. **Veřejný klíč** (hotovo 2026-12-23): ze Zpeněžení pomocí Play → Nastavení zpeněžení → Licencování je v `PLAY_PUBLIC_KEY`
   (`billing/PurchaseSignature.kt`). Podle něj aplikace pozná, že nákup potvrdil Google Play; s klíčem, kterým se podepisuje
   aplikace, nesouvisí. Chybný klíč by zamkl všechny kupující, proto se bez zkoušky nákupu nevydává.
3. **Zkouška nákupu v interním testování** (build s `-Plampyris.play`, licenční tester). Bez ní se nevydává. Vydání
   20 (0.20.0) je v interním testování od 2026-12-23. Zkoušej účtem, který Plus ještě nemá, na jiném telefonu: do seznamu
   „Interní“ (platí i pro testování licence) přidej jeho adresu a pozvánku v něm přijmi. Play nepřijme dvakrát stejný versionCode: před každým dalším nahráním zvyš `versionCode`
   v `app/build.gradle.kts` o 2.
   - [x] karta, která vždy projde: Plus se odemkne hned a nákup v Order management zůstane Zpracováno i po 3 minutách
     (nepotvrzený testovací nákup by Google zrušil). Ověřeno 2026-12-23 druhým účtem,
   - [ ] zamítnutá karta: aplikace řekne, že nákup neproběhl, a nabídne ho znovu,
   - [ ] pomalá karta: „Platba se zpracovává“, po schválení se Plus odemkne, po zamítnutí se vrátí nabídka,
   - [ ] vrácení peněz s odebráním: aplikaci pak otevírej každý den. Plus se zamkne, až se nasčítají 3 dny (mezi dvěma
     otevřeními se počítá nejvýš jeden den), do té doby to obrazovka Plus říká,
   - [ ] odinstalace a nová instalace (jen s daty na serveru, bez serveru by se smazala): Plus se vrátí,
   - [ ] násilně ukončený Obchod Play během ověřování: pomůže „Zkontrolovat znovu“ bez restartu aplikace,
   - [ ] promo kód uplatněný v Obchodě Play: Plus se odemkne po návratu do aplikace,
   - [ ] APK z GitHubu a účet, který není licenční tester: zjistit, jestli Play prodá, a výsledek zapsat do
     `docs/ARCHITECTURE.md`.
4. **Snížený poplatek:** hotovo, Play Console 2026-12-16 oznámila, že skupina účtů je zaregistrovaná k poplatku 15 %.
5. **Pokyny pro recenzenty** (bod 7): nový text uložený 2026-12-23. Promo kód z promoakce „Kontrola Google Play (recenzenti)“ zůstává: 2026-12-23
   ho ještě nikdo neuplatnil (0 z 1).
6. **Řízené publikování** je zapnuté od 2026-12-23. Ke kontrole odesláno 2026-12-23, 13 změn: telefon 20,
   hodinky 1000020 (poznámky dnes v `changelogs/1000021.txt`), texty a hlavní grafika v obou jazycích, snímky hodinek, Zabezpečení údajů (bod 8)
   a typ zařízení Wear OS; k tomu pokyny pro recenzenty. V prohlášení o podkladech vytvořených pomocí AI jsou označené ikona a obě hlavní grafiky, snímky ne; po výměně
   grafiky se musí označit znovu. Do výsledku kontroly v Play Console nic neměnit. Novinky musí říct, že
   Kalendář výdajů má bez Plus jen tento měsíc (v 0.9.1 byl celý zdarma). Verze 0.13.0 ani 0.14.0 na Play nevydávat: další
   funkce by tam byly nejdřív zdarma.
   **Zamítnuto 2026-12-24** z jediného důvodu: popis v obchodě nezmiňoval dlaždice hodinek (WO-G2, versionCode 1000020). Řádek
   o nich vypadl 2026-12-23 při přepisu popisu. Opravené popisy cs i en jsou odeslané znovu 2026-12-24 se stejnými balíčky
   (20 a 1000020); hlídá to `StoreListingTest` v modulu `wear`.
   **Zamítnuto 2026-12-28** jen kvůli balíčku hodinek 1000020: s větším systémovým písmem kulatý okraj ořezával text v seznamu
   rozpočtů (WO-V1). Telefonu Google nic nevytkl. Opravené jsou všechny obrazovky a dlaždice hodinek, nový balíček je 1000021
   (`watchRebuilds` ve `wear/build.gradle.kts`, poznámky `changelogs/1000021.txt`), telefon zůstává 20.
   Znovu odesláno 2026-12-28 (13 změn): nové vydání ve stopě Produkce (Wear OS) s 1000021 nechá 1000020 samo mezi nezahrnutými, takže
   se nic nezahazuje. V obou jazycích jsou i nové snímky hodinek č. 1, 2, 4 a 5 (staré č. 1 a 5 ukazovaly uříznutý text).
   Balíček hodinek vznikl z větve `wear-font-size` (`4e89372`, 0.20.0 a tato oprava), tam patří i značka `v0.20.0`. V interním testování
   hodinek zůstala 1000016 (0.13.0) se stejnou chybou; vydání tam jde testerům hned, bez kontroly.
7. **Po schválení v jednom sezení:** klepnout na Publikovat a hned změnit produkt `ai_features`:
   - **Name / Description:** „Lampyris Plus“; „Longer balance outlook, payment details, fund goal, year and earlier months in
     detail, AI features with your own Google AI Studio key.“ / „Delší výhled zůstatku, podrobnosti plateb, cíl rezervy, rok
     a dřívější měsíce podrobně, AI funkce s vlastním klíčem Google AI Studio.“
   - **Cena ve všech zemích:** Nastavit ceny → vybrat všechny země → Hromadně upravit ceny a zadat **205,79 Kč** (249 Kč bez
     21 % DPH). Potom tužkou opravit Česko na 249 Kč, země eurozóny na 9,99 € a USA na 9,99 $. Bez hromadné úpravy by ostatní
     země zůstaly na cenách odvozených z 59 Kč. Tabulku na závěr vyfotit nebo exportovat.
   - Nepoužívat postupné vydávání po malých procentech: prodlužuje dobu, kdy starší verze prodává „AI“ za novou cenu.
8. **Kontrola naostro:** aktualizovat z Play, otevřít Více → Lampyris Plus a ověřit název, cenu a měnu.
   Potom vrátit na web lampyris.app větu, že kdo si dřív koupil AI funkce, má Plus (`APP_SYNC.md` webu, Rozhodnutí uživatele): do
   změny ceny ji web schválně neříká.
9. **Teprve potom GitHub** (`/lampyris-make-release`, krok 6). APK na GitHubu má o 1 nižší versionCode, takže verze z Play jde
   nainstalovat přes něj.

V aplikaci není žádný odemykací kód. Postup podle nápovědy Play ověřený 2026-12-14
([answer/1153481](https://support.google.com/googleplay/android-developer/answer/1153481),
[answer/16430488](https://support.google.com/googleplay/android-developer/answer/16430488),
[getting-ready](https://developer.android.com/google/play/billing/getting-ready)):

1. **Platební profil:** Správa účtu → Platební profil → Vytvořit nebo vybrat platební profil. Vybraný je profil
   typu Organizace „Ing. Libor Vymětalík“, stejný název jako ověřená organizace vývojářského účtu. Veřejný profil
   obchodníka: Počítačový software, název pro výpis z karty `VYMAK.CZ`. Hotovo 2026-12-14. DPH při prodeji
   spotřebitelům v EU počítá a odvádí Google
   ([answer/138000](https://support.google.com/googleplay/android-developer/answer/138000)). Zdanění tvého příjmu
   z prodeje v ČR nápověda Play neřeší.
   **Poplatek** se skládá ze dvou částí (stav 2026-12): v EHP, Británii a USA 10 % za službu z prvního milionu USD ročně
   a 5 % za Google Play Billing, dohromady 15 %. V ostatních zemích platí zatím dřívějších 15 % místo 30 %, a to jen po
   registraci (skupina účtů a přijetí podmínek). Play Console na ni upozorňuje v oznámeních. Sazby před spuštěním prodeje
   ověř, Google je mění.
2. **Build:** produkty jdou založit, až když je v některé stopě (stačí interní testování) build s knihovnou Google
   Play Billing. Telefonní AAB ji má, oprávnění `com.android.vending.BILLING` přidává knihovna.
3. **Produkt:** Zpeněžení pomocí Play → Jednorázové produkty → Vytvořit jednorázový produkt. Hotovo a aktivní
   2026-12-14.
   - **Product ID:** `ai_features`. Musí odpovídat `PLUS_PRODUCT_ID` v `billing/PlusUnlockRules.kt`. ID nejde změnit
     ani znovu použít, ani po smazání produktu.
   - **Name a Description** anglicky i česky, například „AI features“ / „AI funkce“ a „Receipt scanning, sentence and
     voice entry, rule suggestions and the AI chat. Runs on your own Google AI Studio key.“ / „Čtení účtenek, zadání
     větou i hlasem, návrhy pravidel a chat s AI. Běží na vašem vlastním klíči Google AI Studio.“
   - **Možnost zakoupení:** ID `buy`, typ **Koupit**, rozšířené možnosti výchozí. Aplikace bere první nabídku, kterou
     Play vrátí, takže na ID nezáleží. Nákup jen potvrdí (acknowledge) a nespotřebuje ho, takže zůstane trvale.
   - **Cena:** do vydání Plus 59 Kč, potom 249 Kč (postup výše, krok 7). Pozor: Nastavit ceny → Hromadně upravit ceny bere cenu **bez DPH** (59 Kč dalo v Česku
     69,99 Kč). Cenu pro Česko proto nastav zvlášť tužkou v řádku Česko, tam je včetně DPH. Ostatní země jsou
     přepočtené z 59 Kč bez daně (Slovensko 2,99 €, Německo 2,89 €, USA 2,59 $ bez daně).
   - **Aktivovat.** Neaktivní produkt Play neprodává: aplikace z Google Play pak ukáže „Google Play tu nákup nenabízí“,
     kopie odjinud „Plus se prodává jen ve verzi z Google Play“.
4. **Licenční testeři:** Správa účtu → Testování licence, seznam e-mailů nebo Skupina Google
   ([answer/6062777](https://support.google.com/googleplay/android-developer/answer/6062777)). Zaškrtni seznam
   „Interní“ a Uložit změny. Licenční testeři kupují testovací kartou bez platby a koupit můžou i v kopii nainstalované
   mimo Play. Ostatní testeři v testovacích stopách platí skutečně.
   Uložený seznam se do telefonu nepropsal hned: nákupní dialog ještě několik minut nabízel skutečnou kartu. Na
   „Koupit“ klepni, až dialog ukáže testovací platební metody.
5. **Promo kódy:** Zpeněžení pomocí Play → Propagační kódy (poprvé chce přijetí podmínek) → Vytvořit propagační
   kód, typ Jednorázový produkt → AI features – buy. Začátek a konec jsou v GMT a začátek musí být v budoucnu. Kódy
   se stahují jako `promotion_codes.csv`. První kód (promoakce „Test odemčení AI (prosinec 2026)“) vznikl
   2026-12-14 pro vlastní test.
   Limit je 500 kódů za čtvrtletí a nevyužité kódy propadají
   ([answer/6321495](https://support.google.com/googleplay/android-developer/answer/6321495)). Kód jde uplatnit
   v Obchodě Play; aplikace odemčení zjistí, až se do ní uživatel vrátí.
6. **Kontrola po interním vydání** na Galaxy S24: nákup testovací kartou odemkne AI, po přeinstalaci se odemčení
   vrátí. 2026-12-14: verze 0.9.0 z Play se nainstalovala přes
   0.8.0 z GitHubu a promo kód AI odemkl. Aplikace ale napřed hlásila „Nákup nejde ověřit“ (Obchod Play byl předtím
   přes adb násilně ukončen) a pomohlo až zavřít a znovu otevřít Lampyris. Nákup testovací kartou zatím ověřený není.

### 6. Store listing

- **Main store listing** (en-US) + **přidat překlad** cs-CZ: texty a grafika z `metadata/android/<locale>/`.
- Wear OS snímky se nahrávají v sekci Wear OS téhož listingu. Snímky tabletů jsou volitelné; Lampyris je nemá.
- **Kategorie:** Finance. **E-mail:** info@vymak.cz (stejný jako na webu). **Web:** https://www.lampyris.app.
- **Název:** `Lampyris: Personal Finance` / `Lampyris: osobní finance`. Název typu „Lampyris for Firefly III“ by
  pomohl vyhledávání, ale pravidla Play popisné použití cizí značky v názvu výslovně neřeší, takže je riskantnější.
  „Firefly III“ je proto v krátkém i plném popisu (Play je prohledává).

### 7. App content (formuláře)

Stav 2026-12-14 (Obsah aplikace): hotové je všechno. Hodnocení obsahu (IARC, kategorie ostatní aplikace, nákupy
v aplikaci, obsah mimo balíček kvůli AI) vyšlo PEGI 3, ESRB Everyone, USK 0. Nastavení obchodu: kategorie Finance,
e-mail info@vymak.cz, web www.lampyris.app. Uložené jsou dále zásady ochrany soukromí, reklamy (ne), inzertní ID (ne, `AD_ID` v manifestu není),
státní aplikace (ne), finanční funkce (žádné), zdravotní funkce (žádné), status obchodníka (platí), cílové publikum
(18+, bez volitelného blokování nezletilých) a zabezpečení údajů podle bodu 8.

- **Přihlašovací údaje** (dřív „Přístup k aplikaci“): Play vyžaduje potvrzení plného přístupu včetně placeného obsahu
  a recenzenti nesmějí nakupovat ani zakládat účty. Pokyny (anglicky, limit 500 znaků) proto obsahují Demo režim,
  promo kód z promoakce „Kontrola Google Play (recenzenti)“ (platí do 13. 12. 2027, jednorázový) a klíč Google AI
  Studio jen pro kontrolu, který vložil vývojář. Po uplatnění kódu nebo vypršení promoakce je potřeba nový kód.
  Pozor: dialog „Přidat“ nestačí, uložit se musí i stránka.

Aplikace musí mít odkaz na zásady ochrany soukromí i přímo v sobě: od 0.9.1 je první položkou O aplikaci → Soukromí
(`/privacy`, v angličtině `/en/privacy`).

- **Privacy policy:** https://www.lampyris.app/en/privacy (anglický překlad odkazuje na závaznou českou verzi). Před
  odesláním ke kontrole musí zásady na webu zmínit nákup přes Google Play (bod 5, krok 1).
- **Ads:** No.
- **App access:** All or some functionality is restricted → pokyny níže (musí být anglicky). Demo režim Play výslovně
  nezmiňuje; kdyby recenzentům nestačil, je potřeba testovací Firefly III dostupný z internetu (server v LAN
  nedosáhnou).

  > No account needed. Tap "Try the demo": sample data, all screens work. "Start on this phone" needs no account either.
  > One-time purchase: More > Lampyris Plus. It adds details to six screens (open in the demo) and AI features, which stay
  > locked in the demo and need a Google AI Studio key. Promo code: PROMO Key: KEY Wear OS: install the phone app, start its
  > demo, then open the watch app.

  Do Play Console patří bez zalomení, s novým promo kódem a klíčem místo `PROMO` a `KEY` (do repozitáře je nikdy nepiš).
  I s nimi (kód 23 znaků, klíč 39) se vejde do 500 znaků. Před odesláním ověř, že starý promo kód už někdo neuplatnil.

- **Content rating (IARC):** kategorie „All other app types“; bez násilí, sexu, vulgarit, drog, hazardu a
  komunikace mezi uživateli, nesdílí polohu. Na digitální nákupy odpověz Ano (placené AI funkce).
- **Target audience:** 18+ (podmínky Gemini API vyžadují 18 let; finanční aplikace). Aplikace necílí na děti.
- **News app:** No. **Health:** No. **Government:** No.
- **Financial features:** „My app doesn't provide any financial features“. Lampyris vede evidenci na serveru
  uživatele nebo v telefonu, nepohybuje penězi a nenabízí finanční produkt. Formulář nemá kategorii pro rozpočty nebo evidenci výdajů;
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
- **Personal info → Email address:** collected, optional, App functionality (přihlášení ke schránce uživatele při importu
  výpisů z e-mailu; import přibyl ve verzi 0.10.0, ve formuláři od 2026-12-23).
- **Messages → Emails:** collected, optional, App functionality (text platebních e-mailů do Gemini, jen u pravidel „Jiná banka
  (přes AI)“ a po souhlasu; ve formuláři od 2026-12-23).
- **Encrypted in transit:** No. Aplikace povoluje `http://` k serveru v domácí síti; Gemini i Data Layer šifrují.
- **Režim bez serveru:** data zůstávají zašifrovaná v telefonu a nikam se nepřenášejí, takže podle definice Play se
  neshromažďují. Formulář platí pro celou aplikaci, proto zůstává vyplněný podle režimu se serverem. Záloha je soubor
  zašifrovaný heslem, který si uživatel ukládá sám.
- **Deletion:** se serverem má uživatel data na něm a maže je tam; odhlášení smaže vše z telefonu. Bez serveru je smaže
  volba v Nastavení nebo odinstalace. Vývojář nic neuchovává.
- **Neuvádí se:** čtení oznámení (zpracování jen v telefonu), synchronizace hodinek přes Data Layer (end-to-end
  šifrovaná, mezi zařízeními uživatele).
- **Nákup Plus (Financial info → Purchase history):** neuvádí se. Platbu vybírá Google Play a na platební službu,
  jejíž údaje aplikace nevidí, se vztahuje výjimka. Aplikace jen v telefonu zjistí, že nákup existuje, potvrdí ho přes
  Google Play a uloží si příznak; vývojáři nic nechodí. Data zpracovaná jen v telefonu se neuvádějí. Nápověda
  výslovně neříká, jestli se historie nákupů z Google Play Billing uvádí, takže jde o výklad. Kdyby se někdy nákup
  ověřoval na serveru vývojáře, je potřeba Purchase history uvést.

Druhá možnost, „No data collected“, se opírá o FAQ Play k vlastnímu cloudovému úložišti uživatele. To ale platí jen
tam, kde aplikace data nikdy nezpracovává, a Lampyris je zobrazuje, takže je to riskantnější výklad.

### 9. Kontrola kvality Wear OS (časté důvody zamítnutí)

- [x] Snímky z hodinek 1 : 1, min. 384 px, bez rámečku, masky a popisků; mezi nimi snímek dlaždice.
- [x] Popis zmiňuje dlaždice a komplikace hodinek (WO-G2). Dlaždice Rychlého nastavení v telefonu se nepočítá. Kvůli
  chybějící zmínce byla 0.20.0 poprvé zamítnuta; popis proti manifestu hlídá `StoreListingTest`.
- [x] Černé pozadí aplikace i dlaždic, kulaté rozvržení, úvodní obrazovka s ikonou na černé.
- [x] Náhledy dlaždic 400 × 400 (WO-V10), lokalizované.
- [x] Stejný balíček a podpisový klíč jako telefon (WO-G7). Hodinky se nepřihlašují, data dostávají z telefonu.
- [ ] Hodinky bez telefonní aplikace jen vyzvou k otevření Lampyris v telefonu. Dokumentace u ne-standalone aplikací
  doporučuje nabídnout instalaci telefonní aplikace (CapabilityClient + RemoteActivityHelper); není to povinné.
- [ ] Ověřit na skutečných hodinkách build z Play (stopa Wear OS) se stejně podepsaným telefonem.

- [x] Větší systémové písmo (WO-V1, WO-V16): kvůli němu byla 0.20.0 zamítnuta podruhé. Text se nesmí dostat pod kulatý okraj ani
  pod hodiny a částka se nesmí uříznout, na 192 i 227 dp a s písmem 1,0, 1,24 (největší na Wear OS) i 1,3. Řeší to
  `ui/RoundFit.kt` (viz `docs/ARCHITECTURE.md`), hlídá `RoundFitTest`. Ověřeno 2026-12-28 na obrazovkách vykreslených v kulatém
  rámu na emulátoru telefonu; dlaždice jsou jen spočítané z rozměrů knihovny.

Do příští verze (kontrola kódu 2026-12-24; Google to nevytkl):

- [ ] Dlaždice účtů bez dat z telefonu: „Otevřít“ vede na „Žádné aktivní účty“ místo na pokyny k nastavení (WO-V9).
- [ ] Náhledy dlaždic (WO-V10): nezobrazovat v nich ikonu aplikace, kterou kreslí systém.
- [x] Snímky hodinek č. 1, 2, 4 a 5 přefocené 2026-12-28 v obou jazycích (nový vzhled; na č. 1 a 5 byl vidět text uříznutý okrajem a anglický
  č. 4 měl starší znění). Vykreslené jsou z téže aplikace a ukázkových dat `DEBUG_SNAPSHOT` v kulatém rámu 227 dp na emulátoru telefonu.
