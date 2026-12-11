# Changelog

## Unreleased

- **English UI:** the app is now in English and Czech. It follows the phone's language (English for any other
  language), and the language can be picked in Settings, on the first screen or in the system settings of the app
  (Android 13+). Amounts, dates, demo data and AI answers follow the chosen language.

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
