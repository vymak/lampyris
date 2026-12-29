# Lampyris

**English** | [Čeština](README.cs.md)

A native Android app for your finances. It connects to your own [Firefly III](https://firefly-iii.org) server through
the REST API v1, or works without a server with the data encrypted in your phone. It has been verified against
Firefly III v6.7.15, and the API changes up to v6.7.25 have been reviewed for compatibility. It is written in Kotlin
(Jetpack Compose, Material 3). The user interface is available in English and Czech.

Project website: [www.lampyris.app](https://www.lampyris.app) · Web version (runs in Docker next to your server):
[github.com/vymak/lampyris-web-app](https://github.com/vymak/lampyris-web-app)

You can try the app without a server in **Demo** mode: the sample data lives only in memory and nothing is sent
anywhere.

Lampyris also works **without a server**: your accounts, transactions, budgets, piggy banks, subscriptions, rules,
recurring transactions and attachments stay encrypted in your phone, and you back them up to a file protected with your
password. See [Without a server](#without-a-server).

Lampyris is an unofficial client. It is not affiliated with the Firefly III project or its author.

![Lampyris screens (demo data)](docs/screenshots/nahled_4_lampyris.jpg)

## Features

**Dashboard and charts**
- The dashboard shows:
  - net worth,
  - income, expenses and the remaining budget for the month,
  - accounts,
  - a 6-month income and expense chart,
  - expenses by category,
  - top merchants,
  - budget status with a quick limit edit,
  - upcoming payments and recent transactions.
- Insights: expenses by merchant and tag and income by source, always for a chosen period. Tap a slice or a row to see
  the transactions behind it.
- Monthly comparison (More → Monthly comparison): categories, budgets, merchants or tags over 3, 6 or 12 months with the
  average and the sum, or as the change against the same month a year ago. Tap an amount for its transactions; the table
  exports as CSV.
- Quick search (the magnifier on the Overview): accounts, categories, budgets, tags, piggy banks, subscriptions,
  recurring transactions, templates, groups, rules, shops and payers, transactions, screens and actions in one field.
- Cash flow: a river chart of a chosen period. Income from its sources flows into what you saved, what you spent (by
  budget or by category), the subscriptions still due and what is left in your budgets. Tap a stream for details.
- Spending pace: this month's spending day by day against last month's, with or without subscription payments.
- Spending calendar: a month of daily spending coloured by amount; tap a day for its expenses.
- Each account shows its balance history over time.
- Year in review (More → Year in review): income, expenses and savings of a year, month by month and compared to the year
  before, top categories and merchants, the largest payment, days without spending and more, with a picture to share that
  contains no amounts, accounts or merchants.

**Looking ahead**
- Balance outlook: what your everyday accounts, or one account, may look like in the next 30, 60 or 90 days. It counts
  with subscriptions, recurring transactions, payments that repeat in your transactions, payments entered ahead and your
  usual spending, and shows the lowest point and a likely range. Try "What if I buy something?" without saving anything,
  and see how the outlook would have done in the past months. It needs 8 weeks of transactions; it is an estimate that
  counts one-off expenses and irregular income on average, and it says when it recognizes no regular income.
- Payment monitor: price changes of regular payments with the difference per year, payments that did not come, and
  payments that repeat without being a subscription, which you can add from a filled-in form or hide.
- Emergency fund: how many months you would manage without an income, with all your expenses or with regular payments only,
  how far your goal is, and what share of your income you save. You choose the accounts that count.
- All of this is calculated on the phone from your own data; nothing is written or sent anywhere.
- What is free and what belongs to Lampyris Plus is in the table below.

**Lampyris Plus (optional, a one-time purchase on Google Play)**

| | Free | With Plus |
|---|---|---|
| Balance outlook | 7 days | 30, 60 and 90 days, the lowest point, "What if I buy something?", how accurate it would have been |
| Payment monitor | the cost per year, which payments did not come, how many changed their price or are missing among your subscriptions | their names, the old and new prices, a filled-in subscription for those that are missing |
| Emergency fund | how many months it lasts and what a month costs | the goal, the pace of saving, what your expenses consist of, how long it would last for regular payments only |
| Year in review | the summary and the picture to share | months, categories, what changed the most against last year, merchants, the largest payment and other moments, net worth |
| Monthly comparison | the last 3 months by categories | 6 and 12 months, budgets, merchants, tags, earlier periods, against last year, CSV |
| Spending calendar | this month with the expenses of each day | all the earlier months |
| AI features | – | all of them, with your own Google AI Studio key |

- Everything else is free. No subscription, no ads. "See an example" below a function and "Example" on the Lampyris
  Plus screen show it whole with sample data, and the demo has all but the AI open.
- The price is shown in the app (More → Lampyris Plus). The purchase belongs to your Google account. Whoever bought the AI
  features earlier has Plus.
- Plus can only be bought through Google Play. A copy installed from GitHub offers the purchase when Google Play sells to
  it, otherwise a link to [the version on Google Play](https://play.google.com/store/apps/details?id=cz.vymak.lampyris). On a phone without Google Play these details stay locked
  and everything free works.

**Transactions**
- Withdrawals, deposits and transfers, including split transactions and foreign currency. You can create, edit,
  duplicate and delete them.
- Amount fields count for you: type "120+85,50" or use the + − × ÷ keys under the field.
- Templates: save a transaction you enter often as a template, fill a new one from it in one tap or add it to the
  home screen. Templates are kept only on the phone; only the backup of the mode without a server includes them.
- Search, filters by type and period, and daily totals.
- Bulk edits: long press a transaction, select more and set their category, budget or tags, or delete them.
- Receipts: add many receipt photos and PDFs at once. A receipt whose payment is already recorded is attached to
  it, the others become new expenses. With AI set up the receipts are read for you. A receipt AI is not sure about, or one
  without a date it could read, is not selected until you correct or tick it.
- Attachments: take a photo or pick a file, open it in another app, and delete it.
- Transaction links, for example a refund or a reimbursement.
- CSV export for a chosen period: the server prepares the file (without a server the app does), and the app then shares
  or saves it.
- Financial overview as PDF: income, expenses, categories, merchants, budgets and account balances of a period,
  optionally with every transaction. It is made on the phone.
- Account reconciliation: tick off the transactions of an asset account against a bank statement, find what explains a
  difference, mark them as reconciled and keep a PDF report.

**Statement import**
- Bank statements from a file: CSV from KB+ and ČSOB, ISO 20022 camt.053 XML and GPC (ABO). Lampyris finds what is
  already recorded, recognizes transfers between your accounts, suggests categories and budgets from your rules
  and earlier transactions, and writes nothing until you confirm.
- Statements from e-mail (optional): the app signs in directly to your mailbox over IMAP (Gmail, Seznam, iCloud or
  another server; most need an app password), picks the statements by your rules, also from password-protected ZIP
  files, and marks the processed e-mails. It only runs when you start it. Outlook and Microsoft 365 are not supported.
- Card payments from the text of bank e-mails: ČSOB without AI, other banks with AI.
- With AI set up, "Fill in with AI" chooses the missing categories and budgets from your own.

**Management**
- Accounts of every type: asset, expense, revenue and liability.
- Budgets and their limits, categories, tags and groups.
- Budget planning (the calendar icon in Budgets, or More): the limits of the coming months, up to a year ahead, next to
  what the budgets cost before. Fill a month by copying the one before or from the average spending and see what is left
  to assign of the expected income. A list of the changes is shown for confirmation before anything is written.
- Piggy banks, subscriptions and recurring transactions, including a "Create now" button.
- Rules and rule groups: triggers, actions, a test against past transactions and manual runs.

**Widget, sharing, notifications and quick actions**
- A home screen widget "Month overview": left to spend from your budgets (or spending without budget limits), this
  month's spending and income, and a New expense button (with AI set up also Scan receipt). It refreshes about every
  hour, after you save something and when you leave the app; with Hide amounts or the app lock on it shows no amounts.
- Share to Lampyris from another app: a receipt photo or a PDF invoice is read by the AI and attached (just attached
  without it), other documents are attached, and a payment text goes into "Enter as a sentence" (or into the notes
  without AI). An attached image or PDF has an "Extract" button that fills the transaction from it.
- A Quick Settings tile "New expense".
- Payments from notifications (optional): when the bank or wallet apps you choose announce a card payment, Lampyris
  offers to add it, and a tap opens a filled-in transaction (amount, shop, date and time). It needs notification
  access in the system settings.
- Long press on the app icon: new expense, new income, transfer and, with AI set up, scan a receipt, dictate a
  transaction and the chat.
- Optional notifications (all off until you turn them on):
  - an upcoming subscription payment (on the due date, a day or 3 days before),
  - a budget at 80% and when it is exceeded,
  - an account below an amount you set,
  - a daily reminder to add the day's expenses, skipped on a day you already saved something.
- The checks run in the background about every 6 hours and shortly after you save something, only when your server
  can be reached (at home, for a server on your home network); without a server they need no internet. Nothing comes
  between 9 pm and 8 am. A tap opens the subscription list, the budget or the account.

**Artificial intelligence (optional, part of Lampyris Plus, with your own Google AI Studio key)**
- The AI features run on your own Google AI Studio key. Google charges for its use by its own price list; it is not
  included in Plus. In the EU, Switzerland and the UK, Google's terms require a key with billing turned on. The AI depends
  on Google's service and terms, which may change.
- A photo of a receipt fills in the amount, description and line items (the items go into the notes).
- "Enter as a sentence": type or dictate a transaction, for example "yesterday gas 1,250 from card".
- Rule suggestions based on transactions without a category. A new rule never overwrites a category or budget that a
  transaction already has.
- An **AI chat** (the sparkle icon on the Overview, shown once a key and a model are set): ask about your own data in
  plain words, for example "Where did most of my money go in the last 3 months?". The AI reads what it needs
  (balances, totals, transactions, budgets, subscriptions, piggy banks) through read-only tools and cannot change
  anything. The conversation stays only in the app's memory.
- After you save the key, the app never shows it again; you can only change or delete it. Sending receipts, sending
  text, rule suggestions and the chat each require their own consent.

**Watch app (Wear OS)**
- A companion app for Wear OS watches (Wear OS 4 / API 33 or newer, for example the Galaxy Watch Ultra) shows this
  month's figures (left to spend, spending, income, today's spending), the balances of your asset accounts, the
  recent transactions, the budgets, the piggy banks and the upcoming subscription payments. A budget or a piggy bank
  opens with its progress as a ring around the edge of the screen; a budget's ring has a tick where an even pace
  would be today, and the bezel or a swipe moves to the next one. Two tiles (this month's figures and the balances of
  the first three accounts) and complications for watch faces come with it: left to spend, one budget, one account's
  balance (you choose which when adding them) and today's spending. It is read-only.
- The watch gets its data from the phone app over the Wearable Data Layer and never talks to your server: the token,
  the server address and the custom headers stay on the phone. With Hide amounts or the app lock on, the phone sends
  no amounts at all; Settings → Watch on the phone turns the sending off, or (after verifying) sends the amounts
  despite the app lock, since the watch has no lock of its own for Lampyris.

**Appearance**
- Dark by default, or light, or following the phone. Settings → Color: the Lampyris colors or rose, orange, yellow,
  green, blue or violet, in both themes and on the widget; on Android 12+ also the colors of your wallpaper (Material
  You).

**Languages**
- English and Czech. The app follows the phone's language (English for any other language); you can pick one in
  Settings, with the flags on the first screen or, on Android 13+, in the system settings of the app.
- Amounts and dates follow the language too: "$1,234.56" and "Dec 9, 2026" in English, "1 234,56 Kč" and
  "9. 12. 2026" in Czech. Demo data and AI answers are in the chosen language; a sentence for the AI can be typed in
  either language.

**Privacy and security**
- The privacy policy is at [www.lampyris.app/en/privacy](https://www.lampyris.app/en/privacy); About → Privacy
  links to it.
- The Personal Access Token is encrypted with a key from the Android Keystore. It is never displayed or backed up.
- Without a server, the data and the attachments are encrypted with a key from the Android Keystore too. Android does
  not back them up, so make your own backups; "Delete all data" in Settings removes everything for good.
- Optional app lock (fingerprint, face or device lock) and hiding of amounts. It asks again right after you leave the
  app, after 1 minute (the default) or after 5 minutes. Turning the lock off, a longer delay and opening the stored
  custom headers need the same verification, and with the lock on the app does not show in the recent apps overview (on Android 8–12 this also
  blocks screenshots of the app).
- Signing out removes the server address and token, the cached attachments, receipt photos and exports, the widget's
  figures, the notification thresholds of that server, the recent searches and the mailbox for e-mail statements with
  its passwords. The AI setup stays until you remove the key.
- Notifications ask only your own server or the data in the phone. On the lock screen they show only the kind of alert
  when the system hides sensitive content, and with hidden amounts or the app lock on they contain no amounts.
- The widget does the same; with hidden amounts or the app lock on it shows no amounts.
- The purchase of Lampyris Plus is handled entirely by Google Play: the app only asks the Play Store on the phone
  whether you own it and sends nothing about it anywhere.
- Shared files are copied into the app. With AI set up, a shared receipt photo or PDF is sent to the Google Gemini API
  right away to be read (once you have agreed); other files go nowhere until you save the transaction. You can turn
  the automatic reading off in Settings; the file is then sent only when you tap "Extract".
- E-mail statements: the mail password and ZIP passwords are stored encrypted on the phone, and the app sends them only
  to your mail server, always over TLS with a verified certificate. Statements are read on the phone.
- The AI chat does not get bank account numbers or IBANs: they are masked in descriptions and account names.
- Payments from notifications read only the notifications of the apps you pick, recognize the payment on your phone
  and send nothing until you save the transaction.
- A server on your home network works over `http://` and with a self-signed certificate. For `http://` to an address
  outside a local network the app asks once more before it connects: the token and the data would travel readable. On Android 17 the app asks
  for the local network permission.
- A server behind a gateway such as Cloudflare Access can get custom HTTP headers (service tokens). They are stored
  encrypted like the token and sent only to your server.

## Installation

Requirements: Android 8.0 (API 26) or newer and, unless you use the app without a server, a Firefly III 6.x server.

- **[Google Play](https://play.google.com/store/apps/details?id=cz.vymak.lampyris)**: updates by itself, and Lampyris Plus can be bought there.
- **[GitHub releases](https://github.com/vymak/lampyris/releases)**: the signed `lampyris-X.Y.Z.apk` for phones without
  Google Play. The version from Google Play can be installed over it, unless it is older; without a server make a backup
  first and never uninstall the app, your data exists only in it.

How to build the app yourself is in [CONTRIBUTING.md](CONTRIBUTING.md).

### Watch app

The watch app is `lampyris-wear-X.Y.Z.apk` in the same GitHub release; install the phone app of the same version first.
Without Google Play it is installed over wireless debugging:

1. On the watch, open **Settings → About watch → Software information** and tap **Software version** seven times
   (the names differ slightly between watches).
2. In **Settings → Developer options**, turn on **ADB debugging** and **Wireless debugging**, then choose
   **Pair new device** there. The watch shows an address, a port and a pairing code.
3. On a computer with the Android platform tools, on the same Wi-Fi:

   ```bash
   adb pair <address>:<pairing port>     # enter the pairing code
   adb connect <address>:<port>          # the port shown under Wireless debugging
   adb install lampyris-wear-X.Y.Z.apk
   ```

4. Open Lampyris on the phone once; the watch then shows this month's figures. Add the tiles from the watch's tile
   list and the complications from your watch face's settings.

## Without a server

Choose **Start on this phone** on the first screen and your main currency (it cannot be changed later). Everything
described above works without the internet, except the AI features and the statements from e-mail.

- What a Firefly III server does by itself, the app does the first time it reads your data on a new day, also in the
  background: it creates the due recurring transactions, with their own dates also for the days you did not open the
  app, and the limits of automatic budgets. Your rules run when you save or edit a transaction, and on recurring ones
  unless you turn that off. If the phone's date is more than two days earlier than your data, the app makes nothing and
  asks whether the date is right.
- There are no exchange rates: amounts in different currencies are shown separately and never added up.
- The data is in one phone only and is not synchronized. It cannot be moved between the phone and a Firefly III server
  later. **Settings → Back up** writes everything into one file encrypted with your password: the accounting with the
  attachments, and also templates, low balance limits, the default account, the planned income and your choices in the
  statistics. The other settings of the app (look, app lock, notifications), the AI key and the mailbox with its
  passwords are not in it. **Restore from backup** (in Settings or on the first screen) replaces the data in the phone
  with the file. Nobody can open the file without the password.

## Connecting to your server

1. In Firefly III, open **Options → Profile → Remote access and tokens** (`/profile/oauth`; in older versions it's
   the OAuth tab).
2. Under **Personal Access Tokens**, create a new token, for example "Lampyris", and copy it.
3. In Lampyris, choose **Connect to Firefly III**, enter the server address (such as
   `http://192.168.0.10:8080`) and paste the token. The app checks the connection and stores the token encrypted.

A server behind a gateway that lets apps in by HTTP headers (a Cloudflare Access service token:
`CF-Access-Client-Id` and `CF-Access-Client-Secret`) needs them under **Advanced: custom headers** when connecting, or
later in **Settings → Custom headers**. A gateway that signs in through the `Authorization` header cannot be used: the
app sends its token there; let the `/api/` path through instead.

For the AI features (part of Lampyris Plus), create a key in
[Google AI Studio](https://aistudio.google.com/app/apikey) (in the EU, Switzerland and the UK with billing turned on) and
paste it in **Settings → Artificial intelligence**. The app checks the key and offers the models you can choose from.

## Development

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): stack, packages, conventions and screen contracts (source of truth).
- [docs/API_NOTES.md](docs/API_NOTES.md) and [docs/API_MANAGEMENT_NOTES.md](docs/API_MANAGEMENT_NOTES.md): verified
  Firefly III API details.
- [docs/AI_ATTACHMENTS_NOTES.md](docs/AI_ATTACHMENTS_NOTES.md) and [docs/PHASE4_NOTES.md](docs/PHASE4_NOTES.md):
  Gemini, attachments, links, statistics, export and recurring transactions.
- [docs/OUTLOOK_NOTES.md](docs/OUTLOOK_NOTES.md): the rules of the balance outlook, the payment monitor, the emergency fund
  and the year in review, shared with the web app.
- [docs/UI_KIT.md](docs/UI_KIT.md): visual identity and components.

Some of the documentation is in Czech.

Tests:

```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
# Write integration tests against a TEST user (test-server.env, kept out of git):
FIREFLY_LIVE_TESTS=1 ./gradlew :app:testDebugUnitTest --tests '*LiveServerWriteTest*'
```

The integration tests refuse to run as the instance owner or on an account with more than 200 transactions, and they
clean up after themselves.

GitHub Actions ([.github/workflows/ci.yml](.github/workflows/ci.yml)) runs the unit tests and lint on every push to
`main` and on every pull request. The integration tests skip themselves there.

## License

Copyright © 2026 Libor Vymětalík. The source code is published under the
[PolyForm Strict License 1.0.0](LICENSE.md):

- you may use the app for **noncommercial** purposes (personal use, study, hobby projects),
- you may **not modify** the code, create derivative works from it or **distribute** it (neither modified nor in its
  original form),
- the license does not permit commercial use.

The only exception is contributing: you may fork the repository and change the code, but solely to prepare a pull
request to this repository. You may not publish or distribute your changed version. The exact terms, including the
licensing of your contributions, are in [CONTRIBUTING.md](CONTRIBUTING.md). For any use beyond what the license
permits, contact info@vymak.cz.

## Contributing

Bug reports, ideas and pull requests are welcome. Report bugs and ideas through
[Issues](https://github.com/vymak/lampyris/issues). Before you send a pull request, read
[CONTRIBUTING.md](CONTRIBUTING.md): it explains the terms, the development setup and the coding conventions. Before
your first pull request is merged, you sign the [Contributor License Agreement](CLA.md) online through CLA Assistant.

## Support

Lampyris has no ads and, apart from the optional Lampyris Plus, it is free. If it saves you time and you want to support
further development, you can buy me a coffee on [Ko-fi](https://ko-fi.com/vymak) or [Buy Me a
Coffee](https://buymeacoffee.com/vymetalikl5), or use the **Sponsor** button at the top of this repository.

[![Support me on Ko-fi](https://img.shields.io/badge/Ko--fi-support%20me-FF5E5B?logo=ko-fi&logoColor=white)](https://ko-fi.com/vymak)
[![Buy me a coffee](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-support%20me-FFDD00?logo=buymeacoffee&logoColor=black)](https://buymeacoffee.com/vymetalikl5)
