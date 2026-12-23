# Lampyris Plus

Design notes for the one-time purchase that replaces "AI features". Android only: the web app stays entirely free and
gets none of this. Built on the branch `lampyris-plus` (from `offline-mode`); how it works is in `docs/ARCHITECTURE.md`,
Lampyris Plus.

## 1. Product

- One-time purchase, no subscription, no ads. The product id stays `ai_features` (an id can never be reused); only its
  name, description and price change in Play Console. Whoever bought the AI features owns Plus.
- The price always comes from Google Play. It is 249 Kč (decided 2026-12-23).
- What was free stays free, including the cash flow and the statement import. Two exceptions, decided by the owner on
  2026-12-23: the monthly comparison and the spending calendar keep only a free part. Google Play goes from 0.9.1 straight
  to 0.20.0 (0.13.0 was taken back from the review on the same day), so people there lose only the earlier months of the
  calendar; those with 0.13.0 or 0.14.0 from GitHub lose more. The release notes say it plainly.

| Feature | Free | Plus |
|---|---|---|
| Payment monitor | cost per year and month, **which payments did not come**, how many went up or down in price and what that makes in a year, how many are missing among the subscriptions, the hidden ones | the names and prices of those that changed, the list of those missing among the subscriptions with a filled-in editor |
| Balance outlook | 7 days, whether the lowest point of 90 days comes later | 30, 60 and 90 days, the lowest point, "What if I buy something?", how it would have done before |
| Emergency fund | how many months it lasts, what a month costs | goal, saving pace, split of the expenses, how long with regular payments only |
| Year in review | summary and the picture to share (its footer promotes lampyris.app) | months, categories, the ones that changed the most against last year, merchants, the largest payment and other moments, net worth |
| Monthly comparison | the last 3 months by categories | 6 and 12 months, budgets, merchants, tags, earlier periods, against last year, CSV |
| Spending calendar | this month with the expenses of each day | all the earlier months |
| AI features | – | all, with the user's own Google AI Studio key |

## 2. Principles

- Show a true result from the user's own data and lock only the details. Never invent or round up a finding.
- What may be a problem is never locked: a payment that did not come is named for everybody. Locked is what saves work or
  adds up.
- Hidden values are not rendered: neutral bars take their place, not a blur, so a screen reader or a screenshot cannot
  reveal them. The free part of a screen gets a data type that does not contain them.
- What Plus adds can be seen before buying: "See an example" below the free part shows the same screen with sample data and
  everything open. The user does not have to leave the own data for the demo. The rows of the Plus screen have an "Example"
  too, for those whose data are too few for an offer. The examples have 25 months of sample data, the demo 4.
- No offer without enough data, and an offer promises only what the user's own data has: the accuracy of the outlook with
  enough history, last year's comparison and the largest payment in the year when they are known, earlier months when there
  are any. The outlook needs 8 weeks of transactions; until then it says so and offers no purchase.
- The demo has everything unlocked, with a "Plus" label, so anybody can try it before buying.
- No dialog after the start, no countdown, no made-up discount. Nothing in notifications, the widget, the watch app or
  while a transaction is being entered.
- The app measures nothing. Success is judged from purchases and installations in Play Console.

## 3. Where Plus appears

- **Overview:** one card, only when something was found, in this order: a payment did not come (with its name), a payment
  went up in price (only how many), the year in review from 20 December to the end of January. Closing it hides that
  finding for good; the review closed in December is offered once more in January, when the year is over. An owner sees
  the card too. It says no amount and opens the function, not the purchase.
- **More:** a "Plus" label on the six features and a "Lampyris Plus" row in the App section.
- **Subscriptions:** the existing link to the payment monitor, with the number of findings.
- **Settings → Artificial intelligence:** leads to the Plus screen while locked. So do the hints in Rules and Receipts, which
  say that the AI belongs to Plus. The editor of a transaction offers nothing.
- **Below the free part of the six functions:** one card that says what Plus adds here, with "About Lampyris Plus" and "See
  an example".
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
Do not write that the AI is free and do not name an amount: Google's prices and quotas change. In the EU, Switzerland and
the UK, Google's terms ask for a key with billing turned on, which the cost and the first step of the guide say.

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

With the same signing key the Google Play version installs over the one from GitHub and keeps the data. The build for Google
Play therefore has a versionCode one higher than the APK on GitHub of the same version (`-Plampyris.play`), and the version
goes to Google Play first. On a phone without the Play Store the button is missing and the screen says that Plus can't be
bought there.

Whether Google Play sells to an ordinary user of the GitHub APK is NOT verified. Google says the library is "blocked for
apps that aren't signed and uploaded to Google Play" (<https://developer.android.com/google/play/billing/test/setup>); it
does not say what happens to an APK installed elsewhere with the same key. Test: an account that is not a license tester,
the GitHub APK of a version that is live on Google Play, open the purchase, buy, refund in Order management. Then write
the result to the `PlayPlusUnlock` comment and `docs/ARCHITECTURE.md`; `README*.md` already speaks of both answers.

## 6. Before the sale starts

The steps in order are in `playstore/README.md`, section 5. Open questions:

1. **Version 0.14.0 must not appear on Google Play:** four of the functions were free as a whole in it. Its users from
   GitHub lose their details; the release notes say so.
2. **Purchase in the GitHub APK:** the test from section 5.
