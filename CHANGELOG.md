# Changelog

## 0.3.0 – 2026-12-11

Lampyris can now answer questions about your finances in an AI chat.

### New

- **AI chat:** a new Chat tab, shown once an AI key and a model are set. Ask about your own finances in plain words
  ("How much did I spend this month?", "How am I doing with my budgets?"). The AI reads only the data it needs through
  read-only tools (accounts, totals, categories, budgets, transactions, search, subscriptions, piggy banks, tags) and
  cannot create, change or delete anything. Account numbers, IBANs and notes are never sent. Under each answer the app
  shows what the AI looked at. The chat asks for its own consent before the first message (it can be turned off in
  Settings); the conversation is kept only in memory.

### Changes

- **Clearer privacy texts:** the About screen now describes what each AI feature sends to Google (receipt scanning,
  sentence entry, rule suggestions and the chat), not only receipt scanning.
- **Compatibility:** the Firefly III API changes up to v6.7.17 have been reviewed; the app is verified against
  v6.7.15.

### Upgrading

- Nothing to do. Your server, token and settings are kept. The Chat tab appears once an AI key and a model are set in
  Settings → Artificial intelligence.

## 0.2.0 – 2026-12-11

Lampyris now speaks English as well as Czech.

### New

- **English UI:** the app is now in English and Czech. It follows the phone's language (English for any other
  language), and the language can be picked in Settings, on the first screen or in the system settings of the app
  (Android 13+). Switching takes effect right away, without restarting the app.
- **Formats that match the language:** amounts, numbers, dates and periods use English formats in English
  ("$1,234.56", "Dec 9, 2026") and Czech formats in Czech ("1 234,56 Kč", "9. 12. 2026"). Lists of accounts,
  categories, budgets and tags are sorted by the rules of the chosen language.
- **Demo data and AI in your language:** the demo mode's sample data and the AI's answers and rule suggestions follow
  the chosen language. A sentence for the AI can be typed in either language.
- **Support the author:** the About screen links to Ko-fi and Buy Me a Coffee.

### Upgrading

- Nothing to do. Your server, token and settings are kept. If your phone is set to a language other than Czech, the
  app starts in English; you can switch back to Czech in Settings.

## 0.1.0 – 2026-12-11

The first public release of Lampyris, an unofficial Android client for your own
[Firefly III](https://firefly-iii.org) server. Verified against Firefly III v6.7.15. The user interface is in Czech.

### Highlights

- **Dashboard:** net worth, monthly income, expenses and remaining budget, accounts, a 6-month chart, expenses by
  category, top merchants, budgets, upcoming payments and recent transactions.
- **Transactions:** withdrawals, deposits and transfers, including splits and foreign currency. Create, edit,
  duplicate and delete them, with search, filters, attachments, transaction links and CSV export.
- **Management:** accounts, budgets and limits, categories, tags, groups, piggy banks, subscriptions, recurring
  transactions, and rules with rule groups.
- **Statistics:** expenses by merchant and tag and income by source, plus the balance history of each account.
- **Optional AI (your own Google AI Studio key):** fill in a transaction from a receipt photo, enter a transaction as
  a sentence or by voice, and get rule suggestions.
- **Privacy and security:** the Personal Access Token is encrypted with the Android Keystore, optional app lock with
  biometrics, hiding of amounts, and support for home servers over `http://` or with a self-signed certificate.
- **Demo mode:** try the app without a server, using sample data kept in memory only.

### Requirements

- Android 8.0 (API 26) or newer.
- A Firefly III 6.x server and a Personal Access Token.
