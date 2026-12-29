# Lampyris

**Čeština** | [English](README.md)

Nativní aplikace pro Android na vaše finance. Připojí se k vlastnímu serveru [Firefly III](https://firefly-iii.org)
přes REST API v1, nebo funguje bez serveru s daty zašifrovanými v telefonu. Je ověřená proti Firefly III v6.7.15
a změny API až po v6.7.25 jsou prověřené z hlediska kompatibility. Napsaná je v Kotlinu (Jetpack Compose, Material 3)
a rozhraní je v češtině a angličtině.

Webové stránky projektu: [www.lampyris.app](https://www.lampyris.app) · Webová verze (běží v Dockeru vedle vašeho
serveru): [github.com/vymak/lampyris-web-app](https://github.com/vymak/lampyris-web-app/blob/main/README-cs.md)

Bez serveru lze aplikaci vyzkoušet v režimu **Demo**: ukázková data jsou jen v paměti a nic se nikam neodesílá.

Lampyris funguje i **bez serveru**: vaše účty, transakce, rozpočty, pokladničky, předplatné, pravidla, opakované
transakce a přílohy zůstávají zašifrované v telefonu a zálohujete je do souboru chráněného heslem. Víc v části
[Bez serveru](#bez-serveru).

Lampyris je neoficiální klient. Není spojena s projektem Firefly III ani s jeho autorem.

![Ukázky obrazovek Lampyris (demo data)](docs/screenshots/nahled_4_lampyris.jpg)

## Funkce

**Přehled a grafy**
- Přehled obsahuje:
  - čisté jmění,
  - příjmy, výdaje a zbývající rozpočet za měsíc,
  - účty,
  - graf příjmů a výdajů za 6 měsíců,
  - výdaje podle kategorií,
  - Top obchodníky,
  - stav rozpočtů s rychlou úpravou limitu,
  - nadcházející platby a poslední transakce.
- Statistiky: výdaje podle obchodníků a štítků a příjmy podle zdrojů, vždy za zvolené období. Klepnutím na výseč nebo
  řádek zobrazíte transakce, které za ním jsou.
- Měsíční srovnání (Více → Měsíční srovnání): kategorie, rozpočty, obchodníci nebo štítky za 3, 6 nebo 12 měsíců
  s průměrem a součtem, nebo jako změna proti stejnému měsíci před rokem. Klepnutím na částku zobrazíte její transakce,
  tabulku lze exportovat do CSV.
- Rychlé hledání (lupa na Přehledu): účty, kategorie, rozpočty, štítky, pokladničky, pravidelné platby, opakované
  transakce, šablony, skupiny, pravidla, obchodníci a plátci,
  transakce, obrazovky i akce v jednom poli.
- Peněžní tok: říční graf zvoleného období. Příjmy ze svých zdrojů tečou do toho, co jste ušetřili, utratili (podle
  rozpočtů nebo kategorií), co ještě čeká na pravidelné platby a co zbývá v rozpočtech. Klepnutím na proud zobrazíte
  podrobnosti.
- Tempo výdajů: výdaje tohoto měsíce den po dni proti minulému měsíci, s platbami předplatného i bez nich.
- Kalendář výdajů: měsíc denních výdajů obarvený podle částky; klepnutím na den zobrazíte jeho výdaje.
- U účtu je vývoj zůstatku v čase.
- Rok v číslech (Více → Rok v číslech): příjmy, výdaje a úspory za rok, měsíc po měsíci a proti předchozímu roku,
  největší kategorie a obchody, největší platba, dny bez utrácení a další, i s obrázkem ke sdílení, ve kterém nejsou
  částky, účty ani obchody.

**Pohled dopředu**
- Výhled zůstatku: jak mohou vaše běžné účty nebo jeden účet vypadat v příštích 30, 60 nebo 90 dnech. Počítá
  s pravidelnými platbami, opakovanými transakcemi, s platbami, které se ve vašich transakcích opakují, s platbami
  zadanými dopředu a s obvyklým utrácením. Ukáže nejnižší bod i pravděpodobné rozpětí. Vyzkoušíte si „Co když si něco
  koupím?“, aniž by se cokoli uložilo, a uvidíte, jak by se výhled trefil v minulých měsících. Potřebuje 8 týdnů
  transakcí; je to odhad, jednorázové výdaje a nepravidelné příjmy počítá
  průměrem. Když nepozná žádný pravidelný příjem, řekne to.
- Hlídač plateb: změny cen pravidelných plateb i s rozdílem za rok, platby, které nepřišly, a platby, které se opakují
  a mezi pravidelnými platbami chybí. Ty přidáte z předvyplněného formuláře, nebo skryjete.
- Finanční rezerva: kolik měsíců vydržíte bez příjmu, se všemi výdaji nebo jen s pravidelnými platbami, jak daleko máte
  k cíli a jakou část příjmů ušetříte. Účty, které se počítají, si vyberete.
- Všechno se počítá v telefonu z vašich vlastních dat, nic se nezapisuje ani nikam neodesílá.
- Co je zdarma a co patří do Lampyris Plus, ukazuje tabulka níže.

**Lampyris Plus (volitelné, jednorázový nákup na Google Play)**

| | Zdarma | S Plus |
|---|---|---|
| Výhled zůstatku | 7 dní | 30, 60 a 90 dní, nejnižší bod, „Co když si něco koupím?“, jak přesný by byl v minulosti |
| Hlídač plateb | cena za rok, které platby nepřišly, kolik jich změnilo cenu nebo chybí mezi pravidelnými | jejich názvy, původní a nové ceny, předvyplněná pravidelná platba pro ty, které chybí |
| Finanční rezerva | na kolik měsíců vystačí a kolik stojí měsíc | cíl, tempo spoření, z čeho se skládají výdaje, na jak dlouho vystačí jen na pravidelné platby |
| Rok v číslech | souhrn a obrázek ke sdílení | měsíce, kategorie, co se proti loňsku změnilo nejvíc, obchodníci, největší platba a další okamžiky, čisté jmění |
| Měsíční srovnání | poslední 3 měsíce podle kategorií | 6 a 12 měsíců, rozpočty, obchodníci, štítky, dřívější období, srovnání s loňskem, CSV |
| Kalendář výdajů | tento měsíc s výdaji každého dne | všechny dřívější měsíce |
| AI funkce | – | všechny, s vlastním klíčem Google AI Studio |

- Všechno ostatní je zdarma. Žádné předplatné, žádné reklamy. „Podívat se na ukázku“ pod funkcí
  a „Ukázka“ na obrazovce Lampyris Plus ji ukážou celou na vymyšlených datech a v demu je otevřené všechno kromě AI.
- Cenu ukáže aplikace (Více → Lampyris Plus). Nákup patří k vašemu účtu Google. Kdo si dřív koupil AI funkce, má Plus.
- Plus jde koupit jen přes Google Play. Kopie nainstalovaná z GitHubu nabídne nákup, když jí ho Google Play prodá, jinak
  odkaz na [verzi z Google Play](https://play.google.com/store/apps/details?id=cz.vymak.lampyris). Na telefonu bez Google Play zůstanou tyto podrobnosti zamčené a všechno
  bezplatné funguje.

**Transakce**
- Výdaje, příjmy a převody, včetně rozdělených transakcí (splitů) a cizí měny. Lze je zakládat, upravovat, duplikovat
  i mazat.
- Pole částky umí počítat: napište „120+85,50“ nebo použijte tlačítka + − × ÷ pod polem.
- Šablony: transakci, kterou zadáváte často, uložíte jako šablonu, novou z ní vyplníte jedním klepnutím nebo ji
  přidáte na plochu. Šablony jsou uložené jen v telefonu; obsahuje je jen záloha režimu bez serveru.
- Vyhledávání, filtry podle typu a období a denní bilance.
- Hromadné úpravy: podržte transakci, vyberte další a nastavte jim kategorii, rozpočet nebo štítky, nebo je smažte.
- Účtenky: přidejte najednou víc fotek a PDF. Účtenka, jejíž platba už je zapsaná, se k ní přiloží, z ostatních
  vzniknou nové výdaje. S nastavenou AI se účtenky samy přečtou. Účtenka, u které si AI není jistá nebo na ní nenašla
  datum, se předem nevybere, dokud ji neopravíte nebo nezaškrtnete.
- Přílohy: vyfocení nebo výběr souboru, otevření v jiné aplikaci a smazání.
- Propojení transakcí, například vrácení peněz nebo náhrada.
- Export do CSV za zvolené období: soubor připraví server (bez serveru sama aplikace), aplikace ho pak sdílí nebo uloží.
- Přehled financí v PDF: příjmy, výdaje, kategorie, obchodníci, rozpočty a zůstatky účtů za zvolené období, volitelně se
  všemi transakcemi. Vzniká přímo v telefonu.
- Odsouhlasení účtu: odškrtáte transakce účtu aktiv podle bankovního výpisu, dohledáte, co vysvětluje rozdíl, označíte je
  jako odsouhlasené a uložíte si protokol v PDF.

**Import výpisů**
- Bankovní výpisy ze souboru: CSV z KB+ a ČSOB, XML ISO 20022 camt.053 a GPC (ABO). Lampyris pozná, co už
  je zapsané, rozpozná převody mezi vašimi účty, navrhne kategorie a rozpočty podle pravidel a dřívějších transakcí a nic
  nezapíše, dokud import nepotvrdíte.
- Výpisy z e-mailu (volitelně): aplikace se přes IMAP přihlásí přímo k vaší schránce (Gmail, Seznam, iCloud nebo jiný
  server; většinou je potřeba heslo aplikace), vybere výpisy podle vašich pravidel, i z archivů ZIP s heslem,
  a zpracované e-maily označí. Běží, jen když ji spustíte. Outlook a Microsoft 365 podporované nejsou.
- Platby kartou z textu bankovních e-mailů: ČSOB bez AI, ostatní banky s AI.
- S nastavenou AI vybere „Doplnit přes AI“ chybějící kategorie a rozpočty z těch vašich.

**Správa**
- Účty všech typů: majetek, výdaje, příjmy a závazky.
- Rozpočty a jejich limity, kategorie, štítky a skupiny.
- Plánování rozpočtů (ikona kalendáře v Rozpočtech nebo Více): limity na další měsíce až na rok dopředu vedle toho, co
  rozpočty stály dřív. Měsíc vyplníte zkopírováním předchozího nebo podle průměru útrat a vidíte, kolik z očekávaného
  příjmu zbývá rozdělit. Než se cokoli zapíše, potvrdíte seznam změn.
- Pokladničky, pravidelné platby (předplatné) a opakované transakce, včetně tlačítka „Vytvořit teď“.
- Pravidla a skupiny pravidel: podmínky, akce, test na historii a ruční spuštění.

**Widget, sdílení, oznámení a rychlé akce**
- Widget na ploše „Přehled měsíce“: kolik zbývá utratit z rozpočtů (bez limitů rozpočtů utracená částka), výdaje
  a příjmy tohoto měsíce a tlačítko Nový výdaj (s nastavenou AI i Účtenka). Obnovuje se zhruba každou hodinu, po
  uložení změny a při odchodu z aplikace; se Skrýt částky nebo zámkem aplikace částky neukazuje.
- Sdílení do Lampyris z jiné aplikace: fotku účtenky nebo PDF fakturu přečte AI a přiloží ji (bez AI se jen
  přiloží), ostatní dokumenty se přiloží a text platby se vloží do „Zadat větou“ (bez AI do poznámky). Přiložený
  obrázek nebo PDF má tlačítko „Vytěžit“, které z něj transakci vyplní.
- Dlaždice „Nový výdaj“ v rychlém nastavení.
- Platby z oznámení (volitelně): když vybraná aplikace banky nebo peněženky ohlásí platbu kartou, Lampyris nabídne
  její zápis a klepnutí otevře předvyplněnou transakci (částka, obchodník, datum a čas). Potřebuje přístup
  k oznámením v nastavení systému.
- Podržení ikony aplikace: nový výdaj, nový příjem, převod a s nastavenou AI načtení účtenky, nadiktování transakce
  a chat.
- Volitelná oznámení (všechna vypnutá, dokud je nezapnete):
  - blížící se platba předplatného (v den splatnosti, den nebo 3 dny předem),
  - rozpočet na 80 % a po překročení,
  - účet pod nastavenou částkou,
  - denní připomínka zapsat výdaje, která nepřijde, když jste ten den už něco uložili.
- Kontroly běží na pozadí zhruba každých 6 hodin a krátce po zápisu, jen když je server dosažitelný (u serveru
  v domácí síti tedy doma); bez serveru internet nepotřebují. Mezi 21. a 8. hodinou nic nechodí. Klepnutí otevře
  seznam pravidelných plateb, rozpočet nebo účet.

**Umělá inteligence (volitelná, součást Lampyris Plus, s vlastním klíčem Google AI Studio)**
- AI funkce běží na vašem vlastním klíči Google AI Studio. Jeho používání účtuje Google podle svého ceníku a není v ceně
  Plus. V EU, Švýcarsku a Británii podmínky Googlu vyžadují klíč se zapnutou fakturací. AI závisí na službě a podmínkách
  Googlu, které se můžou změnit.
- Fotka účtenky vyplní částku, popis a položky (ty se zapíšou do poznámky).
- „Zadat větou“: transakci stačí napsat nebo nadiktovat, například „včera benzín 1 250 z karty“.
- Návrhy pravidel podle transakcí bez kategorie. Nové pravidlo nikdy nepřepíše kategorii nebo rozpočet, který už
  transakce má.
- **Chat s AI** (ikona jiskry na Přehledu, zobrazí se, když je nastavený klíč a model): ptejte se na svá data
  běžnou řečí, například „Za co jsem za poslední 3 měsíce utratil nejvíc?“. AI si potřebné údaje (zůstatky, součty,
  transakce, rozpočty, pravidelné platby, pokladničky) přečte přes nástroje jen pro čtení a nic nezmění. Konverzace
  zůstává jen v paměti aplikace.
- Klíč se po uložení už nikdy nezobrazí, jde jen změnit nebo smazat. Odeslání účtenek, odeslání textu, návrhy
  pravidel i chat vyžadují každý svůj vlastní souhlas.

**Aplikace pro hodinky (Wear OS)**
- Doprovodná aplikace pro hodinky s Wear OS (Wear OS 4 / API 33 nebo novější, například Galaxy Watch Ultra) ukazuje
  čísla tohoto měsíce (zbývá utratit, výdaje, příjmy, dnešní výdaje), zůstatky účtů aktiv, poslední transakce,
  rozpočty, pokladničky a nadcházející platby předplatného. Rozpočet nebo pokladnička se po klepnutí otevře s postupem
  jako kruhem po obvodu displeje; kruh rozpočtu má rysku, kde by bylo rovnoměrné čerpání k dnešku, a lunetou nebo
  přejetím přejdete na další. K tomu dvě dlaždice (čísla měsíce a zůstatky prvních tří účtů) a komplikace na
  ciferník: zbývá utratit, jeden rozpočet, zůstatek jednoho účtu (vyberete ho při přidání) a dnešní výdaje. Data jen
  zobrazuje.
- Hodinky dostávají data z aplikace v telefonu přes Wearable Data Layer a s vaším serverem nikdy nekomunikují: token,
  adresa serveru i vlastní hlavičky zůstávají v telefonu. Se zapnutým skrytím částek nebo zámkem aplikace telefon
  žádné částky neposílá; v telefonu v Nastavení → Hodinky posílání vypnete, nebo (po ověření) povolíte částky i se
  zámkem aplikace, protože hodinky pro Lampyris vlastní zámek nemají.

**Vzhled**
- Ve výchozím stavu tmavý motiv, nebo světlý či podle telefonu. Nastavení → Barva: barvy Lampyris nebo růžová,
  oranžová, žlutá, zelená, modrá či fialová, v obou motivech i ve widgetu; na Androidu 12+ i barvy podle tapety
  (Material You).

**Jazyky**
- Čeština a angličtina. Aplikace se řídí jazykem telefonu (pro jiné jazyky použije angličtinu), jazyk lze zvolit
  v Nastavení, vlaječkou na první obrazovce nebo na Androidu 13+ v systémovém nastavení aplikace.
- Podle jazyka se řídí i formát částek a dat: „1 234,56 Kč“ a „9. 12. 2026“ v češtině, „$1,234.56“ a „Dec 9, 2026“
  v angličtině. Ukázková data i odpovědi AI jsou ve zvoleném jazyce, větu pro AI lze napsat v obou jazycích.

**Soukromí a zabezpečení**
- Zásady ochrany soukromí jsou na [www.lampyris.app/privacy](https://www.lampyris.app/privacy), odkazuje na ně
  O aplikaci → Soukromí.
- Personal Access Token je zašifrovaný klíčem z Android Keystore. Nikdy se nevypisuje ani nezálohuje.
- Bez serveru jsou klíčem z Android Keystore zašifrovaná i data a přílohy. Android je nezálohuje, zálohy si proto dělejte
  sami; „Smazat všechna data“ v Nastavení odstraní všechno nenávratně.
- Volitelný zámek aplikace (otisk prstu, obličej nebo zámek zařízení) a skrývání částek. Ptá se znovu hned po
  odchodu z aplikace, po 1 minutě (výchozí) nebo po 5 minutách. Vypnutí zámku, delší prodleva i otevření uložených
  vlastních hlaviček vyžadují stejné ověření a se zapnutým zámkem se aplikace neukazuje v přehledu nedávných aplikací (na Androidu 8–12 to
  zároveň blokuje snímky obrazovky aplikace).
- Odhlášení odstraní adresu serveru a token, přílohy, fotky účtenek a exporty v mezipaměti, údaje widgetu a prahy
  upozornění daného serveru, nedávná hledání a schránku pro e-mailové výpisy i s hesly. Nastavení AI zůstává, dokud
  neodstraníte klíč.
- Oznámení se ptají jen vašeho serveru nebo dat v telefonu. Na zamčené obrazovce ukazují jen druh upozornění, pokud
  systém skrývá citlivý obsah, a se skrytými částkami nebo zámkem aplikace neobsahují částky.
- Pro widget platí totéž; se skrytými částkami nebo zámkem aplikace částky neukazuje.
- Nákup Lampyris Plus celý vyřizuje Google Play: aplikace se jen ptá Obchodu Play v telefonu, zda nákup vlastníte,
  a nic o něm nikam neposílá.
- Sdílené soubory se zkopírují do aplikace. S nastavenou AI se sdílená fotka účtenky nebo PDF hned odešle ke čtení do
  Google Gemini API (až po vašem souhlasu); ostatní soubory nikam nejdou, dokud transakci neuložíte. Automatické
  čtení jde vypnout v Nastavení; soubor se pak odešle, až klepnete na „Vytěžit“.
- E-mailové výpisy: heslo k e-mailu a hesla k archivům ZIP jsou v telefonu uložené šifrovaně a aplikace je posílá jen
  vašemu poštovnímu serveru, vždy přes TLS s ověřeným certifikátem. Výpisy se čtou v telefonu.
- AI chat nedostává čísla bankovních účtů ani IBANy: v popisech a názvech účtů se maskují.
- Platby z oznámení čtou jen oznámení vybraných aplikací, platbu rozpoznají v telefonu a nic neodešlou, dokud
  transakci neuložíte.
- Server v domácí síti funguje i přes `http://` a s vlastním certifikátem. U `http://` na adresu mimo místní síť se
  aplikace před připojením zeptá ještě jednou: token i data by šly čitelně. Na Androidu 17 si aplikace řekne
  o oprávnění k místní síti.
- Server za bránou typu Cloudflare Access může dostat vlastní HTTP hlavičky (service tokeny). Ukládají se šifrovaně
  stejně jako token a posílají se jen na váš server.

## Instalace

Požadavky: Android 8.0 (API 26) nebo novější a, pokud aplikaci nepoužíváte bez serveru, server Firefly III 6.x.

- **[Google Play](https://play.google.com/store/apps/details?id=cz.vymak.lampyris)**: aktualizuje se sám a dá se tam koupit Lampyris Plus.
- **[Vydání na GitHubu](https://github.com/vymak/lampyris/releases)**: podepsané `lampyris-X.Y.Z.apk` pro telefony bez
  Google Play. Verze z Google Play jde nainstalovat přes něj, pokud není starší; bez serveru si předtím udělejte zálohu
  a aplikaci nikdy neodinstalovávejte, vaše data jsou jen v ní.

Jak si aplikaci sestavit, je v [CONTRIBUTING.md](CONTRIBUTING.md) (anglicky).

### Aplikace pro hodinky

Aplikace pro hodinky je ve stejném vydání na GitHubu jako `lampyris-wear-X.Y.Z.apk`; nejdřív nainstalujte aplikaci do telefonu
ve stejné verzi. Bez Google Play se instaluje přes bezdrátové ladění:

1. V hodinkách otevřete **Nastavení → O hodinkách → Informace o softwaru** a sedmkrát klepněte na **Verze softwaru**
   (názvy se mezi hodinkami mírně liší).
2. V **Nastavení → Možnosti vývojáře** zapněte **Ladění ADB** a **Bezdrátové ladění** a tam zvolte **Spárovat nové
   zařízení**. Hodinky ukážou adresu, port a párovací kód.
3. Na počítači s Android platform tools ve stejné Wi-Fi:

   ```bash
   adb pair <adresa>:<párovací port>     # zadejte párovací kód
   adb connect <adresa>:<port>           # port uvedený u Bezdrátového ladění
   adb install lampyris-wear-X.Y.Z.apk
   ```

4. Jednou otevřete Lampyris v telefonu; hodinky pak ukážou čísla tohoto měsíce. Dlaždice přidáte v seznamu dlaždic
   hodinek a komplikace v nastavení ciferníku.

## Bez serveru

Na první obrazovce zvolte **Začít hned v telefonu** a hlavní měnu (později ji nejde změnit). Všechno, co je popsané výš,
funguje i bez internetu, kromě AI funkcí a výpisů z e-mailu.

- Co server Firefly III dělá sám, udělá aplikace, když v novém dni poprvé čte vaše data, i na pozadí: vytvoří splatné
  opakované transakce, s jejich vlastním datem i za dny, kdy jste aplikaci neotevřeli, a limity automatických rozpočtů.
  Vaše pravidla se spustí při uložení nebo úpravě transakce a u opakovaných, pokud to u nich nevypnete. Když je datum
  v telefonu o víc než dva dny dřívější než vaše data, aplikace nic nevytváří a zeptá se, jestli je datum správné.
- Kurzy měn tu nejsou: částky v různých měnách se zobrazují zvlášť a nikdy se nesčítají.
- Data jsou jen v jednom telefonu a nesynchronizují se. Později je nejde přenést z telefonu na server Firefly III ani
  opačně. **Nastavení → Zálohovat** zapíše všechno do jednoho souboru zašifrovaného vaším heslem: účetnictví i s
  přílohami a také šablony, hranice nízkého zůstatku, výchozí účet, plánovaný příjem a vaše volby ve statistikách.
  Ostatní nastavení aplikace (vzhled, zámek, oznámení), klíč k AI a poštovní schránka s hesly v něm nejsou. **Obnovit ze
  zálohy** (v Nastavení nebo na první obrazovce) nahradí data v telefonu obsahem souboru. Bez hesla soubor nikdo
  neotevře.

## Připojení k serveru

1. Ve Firefly III otevřete **Možnosti → Profil → Vzdálený přístup a tokeny** (`/profile/oauth`; ve starších verzích
   záložka OAuth).
2. V části **Personal Access Tokens** vytvořte nový token, například „Lampyris“, a zkopírujte ho.
3. V Lampyris zvolte **Připojit k Firefly III**, zadejte adresu serveru (třeba `http://192.168.0.10:8080`)
   a vložte token. Aplikace spojení ověří a token uloží zašifrovaný.

Server za bránou, která pouští aplikace podle HTTP hlaviček (service token Cloudflare Access: `CF-Access-Client-Id`
a `CF-Access-Client-Secret`), je potřebuje při připojení v sekci **Pokročilé: vlastní hlavičky**, nebo později
v **Nastavení → Vlastní hlavičky**. Bránu, která přihlašuje přes hlavičku `Authorization`, použít nejde: tam aplikace
posílá svůj token; nechte místo toho cestu `/api/` projít.

Pro AI funkce (součást Lampyris Plus) vytvořte klíč v
[Google AI Studio](https://aistudio.google.com/app/apikey) (v EU, Švýcarsku a Británii se zapnutou fakturací) a vložte ho
v **Nastavení → Umělá inteligence**. Aplikace klíč ověří a nabídne modely, ze kterých si vyberete.

## Vývoj

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): stack, balíčky, konvence a kontrakty obrazovek (zdroj pravdy).
- [docs/API_NOTES.md](docs/API_NOTES.md) a [docs/API_MANAGEMENT_NOTES.md](docs/API_MANAGEMENT_NOTES.md): ověřené
  detaily Firefly III API.
- [docs/AI_ATTACHMENTS_NOTES.md](docs/AI_ATTACHMENTS_NOTES.md) a [docs/PHASE4_NOTES.md](docs/PHASE4_NOTES.md):
  Gemini, přílohy, propojení, statistiky, export a opakované transakce.
- [docs/OUTLOOK_NOTES.md](docs/OUTLOOK_NOTES.md): pravidla výhledu zůstatku, hlídače plateb, finanční rezervy a roku
  v číslech, společná s webovou aplikací.
- [docs/UI_KIT.md](docs/UI_KIT.md): vizuální identita a komponenty.

Testy:

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
# Integrační testy zápisu proti TESTOVACÍMU uživateli (test-server.env, mimo git):
FIREFLY_LIVE_TESTS=1 ./gradlew :app:testDebugUnitTest --tests '*LiveServerWriteTest*'
```

Integrační testy odmítnou běžet pod vlastníkem instance nebo na účtu s více než 200 transakcemi a po sobě uklidí.

GitHub Actions ([.github/workflows/ci.yml](.github/workflows/ci.yml)) spouští unit testy a lint při každém pushi do
`main` a u každého pull requestu. Integrační testy se tam samy přeskočí.

## Licence

Copyright © 2026 Libor Vymětalík. Zdrojový kód je zveřejněný pod licencí
[PolyForm Strict License 1.0.0](LICENSE.md):

- aplikaci smíte používat pro **nekomerční** účely (osobní použití, studium, hobby projekty),
- kód **nesmíte upravovat**, vytvářet z něj odvozená díla ani ho dál **šířit** (ani v upravené, ani v původní podobě),
- komerční použití licence nepovoluje.

Jedinou výjimkou je přispívání: repozitář smíte forknout a kód upravit, ale jen kvůli přípravě pull requestu do
tohoto repozitáře. Upravenou verzi nesmíte zveřejnit ani šířit. Přesné podmínky, včetně licencování vašich příspěvků,
jsou v [CONTRIBUTING.md](CONTRIBUTING.md) (anglicky). O jiné využití, než licence povoluje, se dá domluvit na
info@vymak.cz.

## Přispívání

Hlášení chyb, nápady i pull requesty jsou vítané. Chyby a nápady hlaste přes
[Issues](https://github.com/vymak/lampyris/issues), klidně česky. Než pošlete pull request, přečtěte si
[CONTRIBUTING.md](CONTRIBUTING.md): najdete tam podmínky, nastavení vývojového prostředí a konvence kódu. Před
sloučením prvního pull requestu podepíšete online přes CLA Assistant [smlouvu o příspěvcích (CLA)](CLA.md).

## Podpora

Lampyris je bez reklam a kromě volitelného Lampyris Plus zdarma. Pokud vám šetří čas a chcete podpořit další vývoj,
můžete mi koupit kávu na [Ko-fi](https://ko-fi.com/vymak) nebo [Buy Me a Coffee](https://buymeacoffee.com/vymetalikl5),
případně použít tlačítko **Sponsor** nahoře v tomto repozitáři.

[![Podpořte mě na Ko-fi](https://img.shields.io/badge/Ko--fi-podpo%C5%99it-FF5E5B?logo=ko-fi&logoColor=white)](https://ko-fi.com/vymak)
[![Kupte mi kávu](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-podpo%C5%99it-FFDD00?logo=buymeacoffee&logoColor=black)](https://buymeacoffee.com/vymetalikl5)
