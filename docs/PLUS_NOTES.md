# Lampyris Plus

Design notes for the one-time purchase that replaces "AI features". Android only: the web app stays entirely free and
gets none of this. Built on the branch `lampyris-plus` (from `offline-mode`); how it works is in `docs/ARCHITECTURE.md`,
Lampyris Plus.

## 1. Product

- One-time purchase, no subscription, no ads. The product id stays `ai_features` (an id can never be reused); only its
  name, description and price change in Play Console. Whoever bought the AI features owns Plus.
- The price always comes from Google Play. It is 249 Kč (decided 2026-12-23).
- What is free on Google Play today stays free, including the cash flow and the statement import. Two exceptions, decided
  by the owner on 2026-12-23: the monthly comparison and the spending calendar keep only a free part. People who have the
  app from Google Play lose something they had, so the release notes have to say it plainly.

| Feature | Free | Plus |
|---|---|---|
| Payment monitor | cost per year and month, how many payments changed or did not come, the yearly difference | which payments they are, payments missing among the subscriptions |
| Balance outlook | 7 days | 30, 60 and 90 days, lowest point, "What if I buy something?" |
| Emergency fund | how many months it lasts | goal, saving pace, split of the expenses |
| Year in review | summary and the picture to share (its footer promotes lampyris.app) | months, categories, merchants, changes |
| Monthly comparison | the last 3 months by categories | 6 and 12 months, budgets, merchants, tags, earlier periods, against last year, CSV |
| Spending calendar | this month with the expenses of each day | all the earlier months |
| AI features | – | all, with the user's own Google AI Studio key |

## 2. Principles

- Show a true result from the user's own data and lock only the details. Never invent or round up a finding.
- Hidden values are not rendered: neutral bars take their place, not a blur, so a screen reader or a screenshot cannot
  reveal them.
- No offer without enough data. The outlook needs 8 weeks of transactions; until then it says so and offers no purchase.
- The demo has everything unlocked, with a "Plus" label, so anybody can try it before buying.
- No dialog after the start, no countdown, no made-up discount. Nothing in notifications, the widget, the watch app or
  while a transaction is being entered.
- The app measures nothing. Success is judged from purchases and installations in Play Console.

## 3. Where Plus appears

- **Overview:** one card, only when something was found (e.g. a payment got dearer). Closing it hides that finding for
  good. From 20 December to the end of January the card may offer the year in review. An owner sees the card too. It says
  no name nor amount and opens the function, not the purchase.
- **More:** a "Plus" label on the six features and a "Lampyris Plus" row in the App section.
- **Subscriptions:** the existing link to the payment monitor, with the number of findings.
- **Settings → Artificial intelligence:** leads to the Plus screen while locked.
- **Plus screen:** the one place with the price, right under the introduction, with the note about the AI key below the
  button. Order of the list: outlook, payment monitor, emergency fund, year in review, monthly comparison, spending
  calendar, AI last.
- The dialog that used to offer the AI after connecting to a server is gone.
- A copy installed from GitHub: see section 5.

### The owner's badge (approved 2026-12-23)

The app has no profile; the closest thing is the connection card on top of More (`ConnectionHeader`), which the offline
mode has too. Two looks, never mixed: a **filled** amber pill "PLUS" says "you own it", an **outlined** neutral label
"Plus" marks a locked feature.

- **More, connection card:** the filled pill after the title. A long address is shortened, the pill never is. The whole
  card stays one touch target that opens Settings; the pill is not a button.
- **About:** the filled pill next to the version.
- **Plus screen of an owner:** a large plaque with the firefly instead of the price, then the unlocked features and, when
  the key is missing, "AI features: add a Google AI Studio key".
  - cs: „Máte Lampyris Plus“, „Odemčeno natrvalo, bez předplatného. Díky, že Lampyris podporujete.“
  - en: "You have Lampyris Plus", "Unlocked for good, no subscription. Thank you for supporting Lampyris."
- The outlined labels on the features disappear for an owner; the "Lampyris Plus" row stays ("Odemčeno natrvalo" /
  "Unlocked for good").
- Without Plus nothing takes the place of the pill: no grey badge, no "Get Plus". In the demo there is no pill either.
- Shown to everybody who has Plus: earlier AI buyers, promo codes, testers. So no "paid" and no purchase date. It follows
  the remembered answer of Google Play, so it stays while offline and goes away after a refund.
- Colours: `secondary` / `onSecondary` (dark theme 11.7:1), so it follows Material You. Screen reader: "Lampyris Plus".
- Not on the Overview, in the widget, on the watch or in the year picture.

## 4. The user's own AI key

The need for a key is stated before the purchase, on the Plus screen next to the Buy button and on a page of its own.
Do not write that the AI is free and do not name an amount: Google's prices and quotas change.

### Next to the Buy button

- cs: „AI funkce potřebují vlastní klíč Google AI Studio. Jeho používání účtuje Google zvlášť.“
- en: "AI features need your own Google AI Studio key. Google charges for its use separately."

### Page "AI funkce" / "AI features" (before the purchase)

| | Czech | English |
|---|---|---|
| Intro | Účtenky z fotky, zadání větou i hlasem, návrhy pravidel a chat o vašich financích. | Receipts from a photo, entry by sentence or voice, rule suggestions and a chat about your finances. |
| Highlight | **Potřebujete vlastní klíč od Googlu.** Bez něj AI nefunguje. Ostatní funkce Plus klíč nepotřebují. | **You need your own key from Google.** The AI does not work without it. The other Plus features need no key. |
| What | **Co je to za klíč?** Kód, kterým se Lampyris přihlásí ke Google AI vaším jménem. Vytvoříte ho v Google AI Studio s účtem Google. | **What is the key?** A code Lampyris uses to sign in to Google AI on your behalf. You create it in Google AI Studio with a Google account. |
| Why | **Proč není součástí Plus?** Data z účtenek a transakcí jdou z telefonu rovnou do Googlu. Přes server autora neprojdou. | **Why is it not part of Plus?** Data from receipts and transactions goes from your phone straight to Google. It never passes through a server of the author. |
| Cost | **Bude mě to něco stát?** Používání AI účtuje Google podle svého ceníku a není v ceně Plus. Útratu uvidíte v Google AI Studio. | **Will it cost me anything?** Google charges for the use of the AI by its own price list; it is not included in Plus. You can see what you spent in Google AI Studio. |
| Who | **Kdo ho může používat?** Podle podmínek Googlu jen lidé od 18 let. | **Who can use it?** Under Google's terms only people aged 18 or older. |
| Actions | Zpět na Lampyris Plus · Otevřít ceník Googlu | Back to Lampyris Plus · Open Google's price list |

### Guide "Zapnout AI" / "Turn on AI" (after the purchase)

Can be put off ("Udělat to později" / "Do it later"); the rest of Plus works at once.

| Step | Czech | English |
|---|---|---|
| Intro | Plus máte. Zbývá přidat klíč Google AI Studio. | You have Plus. What is left is to add a Google AI Studio key. |
| 1 | **Vytvořte klíč.** Přihlaste se do Google AI Studio, potvrďte podmínky a vytvořte klíč API. | **Create a key.** Sign in to Google AI Studio, accept the terms and create an API key. |
| 2 | **Zkopírujte ho sem.** Lampyris ho ověří a uloží šifrovaně jen v telefonu. Potom už ho nezobrazí. | **Copy it here.** Lampyris verifies it and stores it encrypted on this phone only. It is never shown again. |
| 3 | **Vyberte model.** Doporučený model je předvybraný. | **Choose a model.** The recommended one is already selected. |
| Note | Klíč nikomu neposílejte. Kdykoli ho můžete v Lampyris odebrat a v Google AI Studio zrušit. | Do not send the key to anybody. You can remove it from Lampyris and cancel it in Google AI Studio at any time. |

## 5. The APK from GitHub

One APK for both, no separate build without Plus. The app asks Google Play and shows what it answers:

- `Locked(price)`: Google Play sells to this copy, so the purchase works here as in the Google Play version.
- `NotOffered`: Plus stays locked, the previews are the same and the button is "Pořídit na Google Play" / "Get it on
  Google Play" with a link to the store page. The free features work without limits.
- `Unreachable`: "Check again", as today.

With the same signing key the Google Play version installs over the one from GitHub and keeps the settings, but only when
its versionCode is not lower. With the same versionCode the store may offer only "Open" (not verified), so the installed
copy would stay the one from GitHub. Google Play must therefore not lag behind GitHub (on 2026-12-23: GitHub 17, Google Play 16
in review).

Whether Google Play sells to an ordinary user of the GitHub APK is NOT verified. Google says the library is "blocked for
apps that aren't signed and uploaded to Google Play" (<https://developer.android.com/google/play/billing/test/setup>); it
does not say what happens to an APK installed elsewhere with the same key. Test: an account that is not a license tester,
the GitHub APK of a version that is live on Google Play, open the purchase, buy, refund in Order management. Then write
the result to the `PlayPlusUnlock` comment and `docs/ARCHITECTURE.md`; `README*.md` already speaks of both answers.

## 6. Texts to change with the release

- The store listing says "Everything else in Lampyris is free" and describes the AI purchase; also the product's name and
  description in Play Console, both README files, CHANGELOG, `docs/ARCHITECTURE.md`, `playstore/README.md` and
  lampyris.app.

## 7. Open before the sale starts

1. **0.14.0 on Google Play:** the four features must not appear there for free first, otherwise they would have to be
   taken away.
2. **Users of 0.14.0 from GitHub** already have the four features for free and would lose the details.
3. **Purchase in the GitHub APK:** the test from section 5.
