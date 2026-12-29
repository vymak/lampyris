# Changelog

## 0.20.3 – 2026-12-29

Lampyris now gets right many amounts in budgets, subscriptions, the balance outlook and imported statements that it
counted wrong, and it no longer saves a transaction twice when the server doesn't answer. Versions 0.20.1 and 0.20.2
were of the web app only. If your server runs Firefly III 6.7.25 or newer, you need this version.

### Fixed

**Firefly III 6.7.25**

- **Transactions with Firefly III 6.7.25** (released on December 29, 2026) are listed again. That version answers the request
  of older versions of Lampyris with an empty list, so the overview, transactions, the balance outlook, exports and the
  statement import had nothing to show, and a transaction whose saving wasn't answered would have been saved twice.

**Saving to the server**

- **A transaction moved to an account in another currency:** the amount is now stored in the currency of the new account.
  Until now the server kept the old one, so 25 € in the form became 25 Kč, and swapping the accounts of a transfer
  between two currencies mixed its amounts up. When the transaction already has an amount in that currency (100 Kč with
  4 € paid abroad, or an instalment of a loan in euros), it is filled in, and picking the former account again brings the
  amounts back. With a server, an instalment can't be moved to an account in another currency than the loan, because the
  loan would stop counting it; the app says so.
- **Accounts made by the setup wizard of Firefly III** count again in the total balance, the balance outlook and the
  emergency fund, also on a slow server with many accounts, and editing such an account in Lampyris no longer takes it out
  of your net worth on the server.
- **Saving a transaction again after the server didn't answer** no longer makes a second one when you saved another transaction
  meanwhile, when Android closed the app, or when you touched the field of a new payee. A form that was being saved when the app
  was closed comes back filled in and says that the transaction may have been saved already.
- **An account whose currency you change** keeps its opening balance. Until now the server left it in the old currency, so the
  account showed a balance of 0. If that has happened to you, change the opening balance, save, and set it back.
- **Payments of a subscription you have deleted** can be edited and duplicated again; the server refused every change of them.
- **An account archived on the web** no longer comes back when you save it in a form opened before that.
- **A deposit to a piggy bank** is no longer confirmed without being made when the same amount was added elsewhere since the
  list was loaded. The app says that the amount has changed and loads it again.
- **A foreign amount changed to the currency of the transaction itself** is removed when you save. Until now the app said it
  was saved and the server kept the former one.

**Transaction editor**

- **A second template** replaces the amount of the first one. Until now lunch picked after the rent cost as much as the rent.
  An amount you typed stays.
- **A new transaction left open past midnight** gets the current date and time when you come back to it. One you have already
  started keeps its day, and the app says which one.
- **The calculator** reads three decimals beside × and ÷ as decimals, so an exchange rate or a weight no longer gives a
  thousand times more, and “=” no longer changes a foreign amount in a currency with three decimals.

**Overview, budgets and statistics**

- **What is left of your budgets** counts only limits that haven't ended yet. Until now a year of monthly limits added what
  earlier months hadn't spent, so the budgets and the cash flow allowed several times more per day than you had. A weekly
  automatic limit is no longer spread over the whole month, and its pace isn't compared with weeks that have no limit yet.
- **A budget limit for another period than the one shown** (a year, a quarter, a week across the end of a month) is shown whole,
  with everything spent on its days and a note saying which period it is for. Until now the budgets showed only a share of it by
  days, so 12,000 a year for insurance paid at once in March looked exceeded by almost 11,000, and in April money seemed to be
  left. When a single limit covers the whole period shown, the edit button changes that limit itself. In the cash flow only the
  part for the rest of the period counts as left.
- **Left to spend** on the overview, the widget and the watch, and in the AI chat, is really of this month, also when
  Firefly III is set to show a week or a year.
- **Purchases on the last day of a budget limit** count on the overview, on the watch, in notifications and in the AI chat too,
  so a limit exceeded on the 31st no longer goes unnoticed. Limits that lie inside each other (weeks and a whole month) count
  every payment once.
- **Net worth on the overview** is today's: payments entered ahead no longer lower it in advance. Its change over 30 days
  includes your loans, so paying one off is no longer shown as a loss.
- **The total balance of your accounts** no longer includes credit limits (virtual balances).
- **The daily average and the projection of a budget** no longer multiply payments entered ahead.
- **A limit for a budget in another currency** is offered in the currency of its automatic amount, not in your primary one.
- **Budget planning** knows weekly, quarterly, yearly and other automatic limits. Copying a month no longer adds a second
  limit to them.
- **When another month fails to load,** budgets and categories show the error instead of the previous month's figures, and a
  limit you were typing when Android closed the app is no longer saved to another month.
- **Categories** include what has no category, so the total and the shares are the same as on the overview. Tap the row to see
  those transactions.
- **A payment in another currency** counts once in the statistics, the cash flow and the monthly comparison. An invoice paid to
  an account in euros was shown as an income in your primary currency too.
- **If Firefly III converts amounts to your primary currency,** categories, budgets, the calendar and the year in review count
  payments in other currencies too, so they agree with the overview.
- **The year in review and the PDF overview** compare only the months you had already recorded, so the second year no longer
  looks several times more expensive. The year and the monthly comparison are shown in the currency of your accounts when
  there's nothing in your primary one.
- **After a night with the app open,** the budgets, the cash flow, the subscriptions, the calendar and other screens count with
  the new day and move on to the new month. The sum of a day in the list of transactions is shown only once the whole day is
  loaded.

**Subscriptions**

- **A subscription paid a few days early or late** settles its own due date. A rent sent on the 30th is no longer overdue for
  the whole next month, and a payment you've already made isn't announced again on the overview, on the watch or in
  notifications.
- **What you've paid for subscriptions** is the sum of the real payments, not the average of the range you entered.
- **A subscription that has ended** is no longer expected or overdue.

**Regular payments, balance outlook, payment monitor and emergency fund**

- **When your transactions are not up to date** (a statement imported once a month), the balance outlook, the payment monitor and
  the emergency fund no longer lose your regular payments and income, also beside a card you enter every day. The outlook says
  which account ends when, and counts the payments due since then and the usual spending of those days. The monitor no longer
  says that a payment did not come when it only has not been entered yet.
- **A payment you keep both as a subscription and as a recurring transaction** counts once, also without a link between them.
  A new recurring transaction also stands for what you have paid by hand until it begins, and what you pay after one has ended is
  usual spending again.
- **Regular payments that were left out:** an income, a transfer or a new contract called like one of your subscriptions, payments
  of a deleted subscription, other payments to somebody whom a recurring transaction pays, and a second contract at the same
  company. In turn, a subscription nobody has paid for more than three periods no longer counts, although it is still on, and the
  last invoices after the end of a contract no longer bring it back.
- **A payment entered as several splits** (rent and services, a mortgage) counts whole, not only its smaller part, also when a
  rule stops linking one of them to the subscription because its price has changed. A purchase on a bill is no new price of it.
- **A payment entered ahead** replaces only the one it is entered for: a bonus, a 13th salary or a settlement no longer hides the
  salary or the rent, and a payment entered for another day or under the name of another month no longer counts twice.
- **Transfers between accounts in two currencies** stay in the outlook of the other account when their amount changes, and no
  transfer is expected from or to an account you have archived.
- **A December bonus in the salary** is no longer expected every month: an income has a new amount when it comes twice, or
  when it changes by a few percent.
- **Two payments a month to the same company** (school on the 5th and the 20th) are two monthly payments, not one every two weeks.
  A payment you have hidden in the monitor stays hidden when that is found out.
- **Loans and credit:** interest charged to a loan no longer shortens the emergency fund, what you buy on credit counts once
  together with its instalments, and the fund keeps the regular payments from a credit card that is repaid in full. A new credit
  card without any payment no longer lowers the outlook by its whole limit.
- **The emergency fund in more currencies** counts your accounts and regular payments in other currencies when Firefly III
  converts them.

**Statement import and e-mails**

- **Equal payments in the e-mail sync:** a new payment is no longer taken for a stored one of the same amount on a near day, so
  it isn't left out and its e-mail isn't marked as processed. When it can't be told, Lampyris asks you.
- **Daily and monthly statements** of one format that only number their payments (GPC and some camt.053 files) no longer import
  a payment twice, and neither does a transfer that comes in three statements. Equal payments of two bank accounts you keep as
  one account are both imported.
- **Card payments in another currency from e-mails** are compared with the statement in their own currency: 10 € is no longer
  taken for a payment of 10 Kč. One imported before the statement came is no longer added again at the bank's final rate;
  Lampyris shows it as similar and asks.
- **An instalment of your loan or mortgage** in an imported statement now pays the loan off instead of creating an expense
  account. When it isn't certain, you choose. A shop named like your loan stays a shop.
- **Imported payments keep the payee from the statement.** Until now somebody you had paid before with the same message could
  take their place. A transfer to an account you have closed is imported as a transfer, not as an expense.
- **A payment between three currencies** can no longer be imported with a wrong amount; Lampyris says why.
- **Two e-mail rules for one bank:** card payments are read also when a rule for statements comes first.
- **Leaving a statement review with your changes** asks first, and a payment you enter by hand while reviewing a statement is no
  longer imported a second time.

**Receipts, rules and reconciliation**

- **A receipt of a purchase divided into categories,** or of one paid from an account in another currency, is attached to it
  instead of becoming a second expense.
- **A receipt AI is not sure about,** or one without a date it could read, is no longer selected until you correct or tick it.
- **Receipts saved again after the server didn't answer** are each stored once, also two equal tickets, and no longer take a
  payment to somebody else; Lampyris asks you.
- **A receipt in another currency** fills in the foreign amount in the editor and asks for the amount in the currency of the
  account. Until now 12.40 € was filled in as 12.40 Kč.
- **Amounts in rules:** “1,250” is now a thousand, not 1.25. Check the rules where you have entered an amount with a thousands
  separator.
- **Testing a rule:** its result can be applied only to the period it was tested for. When the server doesn't answer while rules
  are being applied, Lampyris says that they may still be running instead of asking you to try again. Rules created from AI
  suggestions after you had applied the first ones can be applied too.
- **Reconciling a new account:** its opening balance is no longer reported as an older difference.

### Changes

- **Texts:** clearer Czech and US English wording across the app and the watch.

### Upgrading

Nothing to do. Your server, token and settings are kept.

The version on Google Play can be older than this one for some time. Android doesn't install an older version over a
newer one, so wait until Google Play has 0.20.3 or newer, and never uninstall Lampyris first: without a server your data
exists only in it.

## 0.20.0 – 2026-12-23

Lampyris can now be used without a server, with all your data encrypted only in the phone, and Lampyris Plus, a one-time
purchase, adds the details of six functions to the AI features.

### New

- **Lampyris Plus:** one purchase on Google Play, no subscription. It adds the details of six functions (balance
  outlook, payment monitor, emergency fund, year in review, monthly comparison, spending calendar) and the AI features
  with your own Google AI Studio key. Each function keeps a free part; "Changes" below and the table in the README say
  what it is. Whoever bought the AI features has Plus already. Everything else in Lampyris is free.
- **See an example:** below the free part of a function, or with "Example" in More → Lampyris Plus when your own data
  are too few, the same screen opens with sample data and everything Plus adds. Your own data stays as it is. The demo
  has everything but the AI open.
- **Overview:** a card says when a regular payment did not come, when one went up in price, and at the turn of the year
  that your year in figures is ready. Closing it is for good; the review closed in December is offered once more in
  January, when the year is over. With a server it goes through your whole history once a week at most and not on mobile
  data; in between it only asks for the recent transactions when a payment is overdue.
- **The AI key explained:** a page says before the purchase what the key is, why it is needed and that Google charges
  for it; after the purchase a guide helps to add it.
- **Lampyris without a server:** "Start on this phone" on the first screen keeps all your data only in the phone,
  encrypted with a key from the Android Keystore: accounts and transactions, budgets, piggy banks, subscriptions, rules,
  recurring transactions, attachments and links between transactions. Everything works as with a server; only the AI and
  the statements from e-mail need the internet. What a server does by itself (due recurring transactions, limits of
  automatic budgets) the app does when it first reads your data on a new day, also for the days it was not opened. When
  the phone's date is earlier than your data, it makes nothing and asks whether the date is right. Data cannot be moved
  between the phone and a server later, and the main currency cannot be changed.
- **A start without any data:** where an account is missing (a new transaction, a receipt, a statement, a recurring
  transaction, a piggy bank), "New account" creates it and brings you back to what you were filling in. Budget planning
  without a budget offers "New budget".
- **Backup of the data in the phone** (Settings): a file encrypted with your password, which can be restored on another
  phone. It has all the data with the attachments, and also templates, low balance limits, the default account, the
  planned income and your choices in the statistics. Lampyris shows when the last backup was made and warns when it is
  missing or old. A restore can be cancelled, and it also works when the data in the phone is damaged.
- **Installments:** a loan, a debt or a mortgage can be chosen as what an expense pays off, also in recurring
  transactions, and as the source of an income. "New transaction" on the detail of a debt you owe prepares an
  installment. "Enter as a sentence" makes one too: money sent to a loan is an expense and money taken from it an
  income, no longer a transfer without its destination.

### Changes

- **Six functions are no longer free as a whole.** Now part of Lampyris Plus: the outlook beyond 7 days, its lowest
  point and "What if I buy something?"; the names and prices of the payments that changed and the list of those missing
  among your subscriptions; the goal and the details of the emergency fund; the details of the year; in the monthly
  comparison 6 and 12 months, earlier periods, budgets, merchants, tags, the change against last year and the CSV file;
  the earlier months of the spending calendar. Without it you see: 7 days of the balance outlook; what your regular
  payments cost, which of them did not come and how many changed their price or are missing among your subscriptions;
  how many months your emergency fund lasts; the summary of the year with the picture; the last 3 months by categories
  in the monthly comparison; this month in the spending calendar. All six were free as a whole in 0.14.0 from GitHub; on
  Google Play, where the version before this one is 0.9.1, only the spending calendar was.
- **Payment monitor:** it no longer says a payment did not come when it came at a new price and only was not linked to
  its subscription, or when you have not entered or imported the last days yet. Two contracts at one company no longer
  mix. Prices in a foreign currency are compared in that currency, so a moving exchange rate is no new price. An amount
  that differs a little every time counts as a new price only when it changes by more than 10%, and a payment that
  usually comes a few days after its due date is not missing before that. A payment you have hidden stays hidden when
  another purchase at the same merchant is added.
- **Subscriptions:** the button of the payment monitor says how many payments did not come or went up in price.
- **The offer of the AI features** after connecting to a server is gone. The purchase is in More → Lampyris Plus.
- **The watch app with a larger font:** the round edge no longer cuts into names and amounts, and amounts are no longer cut
  short. Rows are centered, a long amount gets smaller, and where the details of a budget or a piggy bank do not fit
  inside the ring, they are a list you scroll, also with the bezel. The accounts tile shows two accounts instead of three
  on a small watch or with a larger font.
- **Purchase on Google Play:** when Google Play stops listing your purchase (another account in the Play Store, for
  example), Plus and the AI features stay open for at least 3 days and the Plus screen says what to check. They used to
  lock at once. A payment that went through counts also when the purchase window ended with an error.
- **Texts for both ways of use:** the import, receipts, reconciliation, attachments, budgets and rules no longer speak
  of the server where it makes no difference, and About → Privacy says where your data is with a server and without one.
  The rule trigger "Any transaction (always matches)" is now called "Any expense, income or transfer", which is what a
  server means by it; the rules work as before.
- **Empty screens** of the overview, the payment monitor and the year in review say what is missing when there is no
  data yet.
- **First screen:** it asks first how you would like to start: on this phone, which needs no account and suits most
  people, or with your own Firefly III server. The question mark helps to choose. The form for the server opens after
  that, and going back stops a connection that takes too long.
- **Demo:** it behaves more like a server. Rules run on new and edited transactions, and the search knows the same
  operators as Firefly III. The way out of it is now called "Start with your own data", because it leads also to the use
  without a server.
- **Bulk edits from a search** change only the parts of split transactions the search has found, with a server also
  those the list has not loaded yet. Before deleting, the app says that split transactions go whole.
- **Connecting without encryption:** the "Connect" button now also asks before it sends the token to an `http://`
  address outside the home network. Until now only confirming on the keyboard asked; the button showed just the warning
  under the address.
- **More:** the card with the server or the state of your data is visible right after opening; it used to hide above the
  list.
- **Balance outlook and emergency fund:** a payment that came without being linked to its subscription is no longer
  expected once more, and a subscription added for a payment that has been coming all along is no longer counted twice.
  A recurring transaction with a limited number of repetitions that was paused goes on with the dates the server lists.
- **Statement import:** the suggested category and budget are those your rules really leave: the last matching rule
  decides, not the first, "Stop further rules" ends only its own group, and "at least" and "at most" count the amount
  itself too. Rules of a switched-off group no longer suggest anything, and a payment once saved without a payee no
  longer turns a shop into cash.
- **Recurring transactions and piggy banks:** what you have typed stays when Android stops the app in the background.
- **Statements from e-mail:** when there are only e-mails that were processed already, the app says how to import such a
  statement again.

### Upgrading

Nothing to do. Your server, token and settings are kept, and whoever bought the AI features has Lampyris Plus.

Lampyris Plus is sold only through Google Play. If Google Play does not sell it to a copy from GitHub, install the
version from Google Play over it and never uninstall Lampyris first: without a server your data exists only in it. On a
phone without Google Play, Plus cannot be bought and the parts listed in Changes stay locked.

## 0.14.0 – 2026-12-22

Lampyris now also looks **ahead**: an outlook of your balance, a monitor of regular payments, an emergency fund and your
year in review. And a **full review of the app** found mistakes in amounts, imports and writes with a bad connection;
they are fixed.

### New

- **Balance outlook** (More): what your balance may look like in the next 30, 60 or 90 days, from your subscriptions,
  recurring transactions, payments that repeat on their own and your usual spending. It shows the lowest point, a likely
  range and what it counts with, lets you try "What if I buy something?" and tells how it would have done in the past
  months. It needs 8 weeks of transactions and says when it recognizes no regular income.
- **Payment monitor** (More, or Subscriptions): regular payments that went up or down in price and what that makes in a year,
  payments that did not come, and payments that repeat in your transactions without being a subscription. "Add" opens a
  filled-in subscription, "Hide" puts a payment aside.
- **Emergency fund** (More): how many months you would manage without an income, also with regular payments only, how far
  your goal of 3, 6 or 12 months is and what share of your income you save. You choose the accounts that count.
- **Year in review** (More): what a year brought, cost and saved, month by month and compared to the year before, where the
  money went, the largest payment, the busiest shopping day, days without spending and more. A picture to share shows
  it without any amounts, accounts or merchants.

Everything is calculated on the phone, nothing is written to Firefly III and nothing is sent anywhere.

### Changes

- **Saving without an answer:** when the connection drops while a transaction is being saved, saving it again no longer
  takes an older equal payment of the same day for the lost one (the second of two equal tickets was never stored). The
  lists load again after a change or a deletion whose answer was lost.
- **Transaction editor:** changing the date keeps the day the server shows also in another time zone, an emptied payee is
  really removed, switching the accounts of a transfer between two currencies switches the amounts too, and amounts take
  as many decimals as their currency has.
- **Statement and email import:** two equal payments of one day are no longer taken for one, a payment that may already
  be stored is marked and left to you, card payments pair with the closest day, and the balance check uses the day the
  statement ends. In a CSV file a quotation mark inside a text (a 24" monitor) no longer swallows the payments behind
  it, and a file with an unclosed one is refused.
- **Receipts:** what you typed is never overwritten by the AI that started reading in the meantime.
- **Overview:** the balance of the month covers the whole month like the tiles above it, and a new month never shows the
  figures of the last one.
- **Budgets:** the limit sheet no longer saves an amount of one currency into another, and the PDF report compares
  spending with limits only when they cover the whole period.
- **Piggy banks:** removing an account with savings or lowering the target works after you confirm it, and a piggy bank
  without a start date stays without one.
- **Accounts:** an account with a negative virtual balance can be edited.
- **Rules:** a rule whose answer was lost is not created twice, and a failed move puts the rule back.
- **AI:** account and card numbers are masked in more ways of writing them, while amounts and dates next to them stay
  readable. "Left to spend" is given only for a whole calendar month and long lists say what was left out of them.
- Dialogs restored by the system no longer show the texts typed for another tag, category, group or piggy bank.

### Upgrading

Nothing to do. Your server, token and settings are kept.

## 0.13.0 – 2026-12-21

Lampyris can now **wear your color**: rose, orange, yellow, green, blue or violet instead of the Lampyris colors,
and quick search finds recurring transactions, templates, groups, shops and payers.

### New

- **Color** (Settings → Color): besides the Lampyris colors, rose, orange, yellow, green, blue or violet for buttons,
  highlights and backgrounds, in the light and the dark theme and on the home screen widget. Material You (the
  wallpaper's colors) still wins while it is on.
- **Quick search** also finds recurring transactions (with their next date), templates (a tap starts a new transaction
  from one), groups, and shops and payers (expense and revenue accounts).

### Changes

- The first screen offers the languages as small flags, and the language in Settings shows its flag too.
- **Texts:** in Czech, subscriptions are now "pravidelné platby" everywhere, and the English texts read more naturally
  ("email", American spelling). In English, the CSV export is named `lampyris-transactions-…` and the watch's
  complication previews show English names and dollars.
- **Compatibility:** the Firefly III API changes up to v6.7.23 have been reviewed. In Demo mode the "set amount" rule
  action leaves reconciled transactions alone, as Firefly III does since v6.7.22.

### Upgrading

Nothing to do. Your server, token and settings are kept.

## 0.12.1 – 2026-12-17

Lampyris **asks for the right thing** again when Settings want your fingerprint, face or screen lock.

### Changes

- Every confirmation in Settings does its own action again: turning the app lock off, a longer lock delay, amounts on the
  watch despite the lock and opening the custom headers. In 0.12.0 each of them opened the custom headers instead, so
  the lock delay could not be made longer and the lock could not be turned off. In 0.10.0 and 0.11.0 turning the app
  lock off turned on the amounts on the watch instead.

### Upgrading

Nothing to do. Your server, token and settings are kept. If you tried to turn the app lock off in 0.10.0 or 0.11.0, look
at Settings → Watch: "Amounts despite the app lock" may be on without you having asked for it.

## 0.12.0 – 2026-12-17

Lampyris can now **lock again as soon as you leave it**, and it is hardened in the places a security review of the app
found.

### New

- **App lock delay** (Settings → Privacy): the lock can ask again right after you leave the app, after 1 minute (as
  before) or after 5 minutes. Taking a receipt photo or picking a file does not count as leaving. A longer delay needs
  your fingerprint, face or screen lock, like turning the lock off.

### Changes

- Connecting over `http://` to an address outside a local network asks once more: the token and your data would travel
  unencrypted over the internet.
- The stored custom headers open only after your fingerprint, face or screen lock.
- Attachments that another app would run or install are not opened from the app: SVG and XML files and certificates,
  besides app packages and web pages as before.
- With the **app lock** on, notifications (payments due, budgets, low balances and payments offered from bank
  notifications) no longer show amounts, like the home screen widget.
- Before a text goes to the Google Gemini API (AI chat, card payments from bank e-mails, rule suggestions), account
  numbers are found in more of the ways they are written: IBANs in small letters or split by hyphens and non-breaking
  spaces, Czech account numbers written with spaces ("123 456 789 / 0800") and short ones ("12345/0800"). A whole card
  number is hidden too. An amount right behind an IBAN is no longer hidden with it.
- A crafted bank e-mail or statement file can no longer keep the import busy for minutes or run the app out of memory
  (the reading of HTML e-mails and of XML statements).

### Upgrading

Nothing to do. Your server, token and settings are kept. The app lock keeps asking after 1 minute until you choose
another delay, and opening the stored custom headers now asks for your fingerprint, face or screen lock.

## 0.11.0 – 2026-12-17

Lampyris can now plan your **budgets for the months ahead** and show how your spending changes **from month to month**.

### New

- **Budget planning** (the calendar icon in Budgets, or More → Budget planning): the limits of one month at a time, up to a
  year ahead, next to what each budget cost last month and on average. Copy the month before or fill it in from the
  average spending. What is left to assign of the expected income (the average of the last three whole months, or your
  own number) follows the typing. Every change is listed before it is written, a limit changed elsewhere meanwhile is
  not overwritten, and a limit the server refuses stays typed in.
- **Monthly comparison** (More → Monthly comparison): categories, budgets, merchants or tags over 3, 6 or 12 months with the
  average and the sum, or as the change against the same month a year ago. Months above a row's average stand out, a tap
  on an amount leads to its transactions, and the table can be saved or shared as CSV.
- The quick search finds both screens.

### Changes

- Signing out also forgets the expected income of the budget planning.

### Upgrading

- Nothing to do. Your server, token and settings are kept.

## 0.10.0 – 2026-12-16

Lampyris can now **import bank statements** from a file or straight from your e-mail, work through a pile of receipts
at once, edit many transactions together and find anything from one search field. You can also reconcile an account with
a statement and keep a PDF of your finances.

### New

- **Statement import** (More → Statement import): CSV from KB+ and ČSOB, ISO 20022 camt.053 XML and GPC (ABO). The app
  picks the account by its number, finds the payments that are already in Firefly III, recognizes transfers between
  your accounts and suggests categories, budgets and counterparties from your rules and earlier transactions. Nothing
  is written until you confirm, and a file that does not add up is refused with the line and the reason.
- **Statements from e-mail** (Settings → E-mail statements): the app signs in directly to your mailbox over IMAP,
  picks the statements by your rules per bank, also from password-protected ZIP files, and after the import marks the
  e-mails as processed (optionally as read, or moves them). The passwords are stored encrypted on the phone. E-mails
  processed in Lampyris web are skipped here and the other way round.
- **Card payments from bank e-mails:** ČSOB notices are read without AI, those of other banks with AI after a separate
  consent. A statement that repeats the payment later finds it.
- **Fill in with AI** in the import chooses missing categories and budgets from your own.
- **Receipts** (More → Receipts): add or share many photos and PDFs at once. A receipt whose payment is already in
  Firefly III is attached to it and fills in only an empty category and budget; the others become new expenses.
- **Bulk edits:** long press a transaction, select more and set their category or budget, add or remove tags, or
  delete them, with the progress and a result for each.
- **Reconcile an account** (the tick in the detail of an asset account, or right after a statement import): copy the
  period and the balances from the statement and keep ticked only the transactions that are on it. The app shows the
  difference and a transaction that explains it, marks the ticked ones as reconciled in Firefly III and can book the
  difference as a correction. The result can be saved or shared as a PDF report.
- **Financial overview as PDF** (Transactions → ⋮ → Export): income, expenses, categories, merchants, budgets and account
  balances of a period, optionally with every transaction. It is made on the phone.
- **Quick search** (the magnifier on the Overview) looks through accounts, categories, budgets, tags, piggy banks,
  subscriptions, rules, transactions, screens and actions.

### Changes

- **Insights:** a tap on a slice or a row shows the transactions behind it; opening the account moved to a button.
- The editor warns when a transaction is already reconciled with a statement.
- Signing out also removes the mailbox for e-mail statements and the recent searches.

### Upgrading

- Nothing to do. Your server, token and settings are kept.
- Statements from e-mail are off until you set up a mailbox in Settings; most mail providers need an app password.

## 0.9.1 – 2026-12-14

The privacy policy is now one tap away in the app, as **Google Play** asks.

### Changes

- **Privacy policy in the app:** About → Privacy now opens the privacy policy on the website (in English or Czech,
  by the app's language).

### Upgrading

- Nothing to do. Your server, token and settings are kept.

## 0.9.0 – 2026-12-14

Lampyris is getting ready for **Google Play**: the AI features become a one-time purchase in the app installed from
there.

### Changes

- **AI features are a one-time purchase on Google Play:** receipt scanning, sentence and voice entry, rule suggestions
  and the AI chat are unlocked by a one-time purchase in the app installed from Google Play (Settings → Artificial
  intelligence, where Google Play's price is shown). They still run on your own Google AI Studio key. The purchase
  belongs to your Google account, so it comes back after reinstalling or on a new phone; a payment that is completed
  later (for example in cash) unlocks once Google Play confirms it, and a Google Play promo code works too. A copy of
  the app installed from GitHub no longer offers the AI features.
- After you connect to your own server, the Overview tells you once about the AI features and where to unlock them;
  Open settings goes straight to the Artificial intelligence section.
- **Tile previews on the watch:** when you add a tile, the watch shows a preview of it (this month, accounts) in
  English or Czech instead of the app icon.

### Upgrading

- From the GitHub APK: the AI features are no longer available there. A Google AI Studio key you saved stays encrypted
  on the phone until you remove it in Settings → Artificial intelligence.
- Otherwise nothing to do. Your server, token and settings are kept.

## 0.8.0 – 2026-12-13

Lampyris now comes with a **watch app for Wear OS**: this month's figures, account balances, budgets, piggy
banks and upcoming payments on your wrist, with tiles and complications.

### New

- **Watch app (Wear OS):** a companion app for Wear OS watches (Wear OS 4 / API 33 or newer, for example the Galaxy
  Watch Ultra) shows this month's figures and today's spending, the account balances, the recent transactions, the
  budgets, the piggy banks and the upcoming subscription payments. A budget or a piggy bank opens with its progress as
  a ring around the edge of the screen (a budget's with a tick for an even pace by today); the bezel moves to the next
  one. Two tiles (this month, the first three accounts' balances) and complications for watch faces (left to spend,
  one budget, one account's balance, today's spending) come with it. It is read-only and gets its data from the phone
  app over the Wearable Data Layer: the token and the server address stay on the phone, and with Hide amounts or the
  app lock on no amounts are sent. Settings → Watch (shown once a watch has the app) turns the sending off, or sends
  the amounts despite the app lock after you verify yourself. The watch app is a separate APK in the release.

### Upgrading

- Nothing to do. Your server, token and settings are kept.
- The watch app is a separate APK, installed on the watch with wireless debugging (see the README).

## 0.7.0 – 2026-12-12

Lampyris can now save **transaction templates**, compare this month's spending pace with last month's, show a
spending calendar, calculate in amount fields and connect to a server behind a gateway with custom headers.

### New

- **Calculator in amount fields:** type a calculation such as "120+85,50" or "3×49,90" into the amount of a
  transaction, a split, a foreign amount, a recurring transaction, a piggy bank or a budget limit. The result shows
  under the field and is saved; while the field has focus, a row of keys adds + − × ÷ (most number keyboards have no
  plus) and = replaces the calculation with its result.
- **Transaction templates:** in a transaction's menu, Save as template keeps its type, accounts, amount, description,
  category, budget, tags and notes. A new transaction offers Templates under the amount; More → Templates lists them,
  renames or deletes them and adds one to the home screen as a shortcut. An account, category, budget or tag that no
  longer exists is left out with a note instead of being created again. Templates stay on the phone and are not backed
  up.
- **Spending pace** on the Overview: this month's spending day by day against last month's, with how much more or less
  you have spent by the same day. Without subscriptions leaves out payments linked to a subscription.
- **Spending calendar** (Calendar on the Spending pace card, or More → Spending calendar): a month of daily spending
  coloured by amount, the month's total and daily average; tap a day for its expenses.
- **Custom headers** for a server behind a gateway such as Cloudflare Access (service tokens): Advanced: custom
  headers when connecting, or Settings → Custom headers, which tests the connection before saving. The headers are
  stored encrypted like the token and sent only to your server.

### Changes

- **Overview:** the note "CZK only; other currencies omitted" on the Spending by category card sits under the chart
  instead of over the donut.

### Upgrading

- Nothing to do. Your server, token and settings are kept.
- Templates are kept only on the phone and are not backed up; they are removed when you sign out.

## 0.6.0 – 2026-12-12

Lampyris can now draw where your income flows as a river, and a security review made signing out, sharing,
the app lock and the AI chat more careful.

### New

- **Cash flow** (Detail on the Overview's Income and expenses card, or More → Cash flow): a river chart of a chosen
  period. Income flows in from its sources and splits into what you saved, what you spent (expandable by budget or by
  category, with overspending hatched), the subscriptions still due this month and what is left in your budgets; when
  spending is higher than income, the deficit flows in from the side. Tap a stream for its share of the income and a
  link to its budget, category, income account or subscriptions. Light particles drift down the river while you look
  (not with system animations off).
- **Read shared receipts right away** (Settings → Artificial intelligence, on by default): turn it off and a receipt
  photo or PDF shared to Lampyris is only attached; it is sent to the AI when you tap Extract.

### Changes

- **Signing out cleans up:** besides the server address and the token, the app now removes downloaded attachments,
  receipt photos and CSV exports from its cache, the widget's figures, the low balance thresholds stored for that
  server and its notifications still shown. The AI setup stays.
- **App lock:** turning it off asks for your fingerprint, face or screen lock first. On Android 8–12 the app no
  longer shows in the recent apps overview while the lock is on; there this also blocks screenshots of the app
  (Android 13 and newer already hid it and keeps screenshots).
- **AI chat:** bank account numbers and IBANs in transaction descriptions and in account names are masked before
  they are sent, as the consent text has promised. Other numbers, such as variable symbols, stay.
- **Safer handling of what the server sends:** an attachment that is an app package, a web page or a script is not
  opened in another app, and downloads, the CSV export and the connection test have size limits.
- Sharing to Lampyris before the app is set up no longer copies the file, and a shared file nobody opened is removed
  when the next one comes.
- Payments from notifications read only the beginning of a long notification.
- **About** links to the project website, www.lampyris.app.
- **Budget and category detail** opened from another screen with a period (Cash flow) shows that period instead of
  the current month.

### Upgrading

- Nothing to do. Your server, token and settings are kept.
- Shared receipts are still read by the AI right away; turn this off in Settings → Artificial intelligence if you
  only want them attached.

## 0.5.0 – 2026-12-12

Lampyris can now offer to add the card payments your bank or wallet apps announce, take receipts and PDF invoices
shared from other apps, extract a transaction from an attachment and show this month's figures in a home screen widget.

### New

- **Home screen widget "Month overview":** left to spend from your budgets (or spending without budget limits), this
  month's spending and income, and New expense (with AI set up also Scan receipt). It refreshes about every hour,
  after you save something and when you leave the app, and follows the app's theme; with Hide amounts or the app lock
  on it shows no amounts.
- **Share to Lampyris:** a receipt photo or a PDF (an invoice, an e-shop receipt) shared from another app is read by
  the AI and kept as an attachment (without the AI, if you decline its consent or if the reading fails, it is just
  attached); Word, Excel and other documents Firefly III takes are attached, and a payment text goes into Describe
  it, sent only when you tap Fill in (without the AI it goes into the notes). Lampyris also shows up for apps that
  share several files at once or send a PDF as a generic file without an extension (recognized by its content, as
  when you add a file in the editor); a file of a type it cannot tell is refused right away instead of after saving.
- **Extract an attachment:** an image or PDF attached in the editor has an Extract button that fills the transaction
  from it with the AI, like a scanned receipt (Undo restores the form).
- **Quick Settings tile** "New expense".
- **Payments from notifications** (Settings → Payments from notifications, off until you turn it on): when the bank or
  wallet apps you pick announce a card payment, for example in a text message or Google Wallet, Lampyris offers "Add
  this expense?". A tap opens a new transaction with the amount (another currency as the foreign amount), the shop,
  the date and the time filled in; you pick the account and save. The payment is recognized on the phone and nothing
  is sent until you save. It needs the system's notification access; a sample offer shows how it works.

### Changes

- **Smoother:** a transaction's icon grows from the list into its detail, and the editor gives haptic feedback when
  you switch the type, save or need to fix a field; hiding amounts on the Overview does too.
- **Faster start:** the app ships a Baseline Profile, so the start and the common screens run compiled from the first
  launch.
- **About:** the privacy section describes the widget, sharing and payments from notifications.

### Upgrading

- Nothing else to do. Your server, token and settings are kept.
- The AI asks for its receipt consent once more: it now covers PDFs and attachments read with Extract, not only
  receipt photos.
- Payments from notifications need the system's notification access. For an app installed from an APK, Android may
  first ask you to allow restricted settings in App info (the settings screen explains how).

## 0.4.1 – 2026-12-12

Lampyris now links a transaction's payee to its account and has a tidier transaction detail, editor, Overview and AI
chat.

### Changes

- **Transaction detail:** the payee and the payer open their account with all its transactions, like the asset
  account does. The type pill under the date is gone (the icon, colour and sign already say it), and Add attachment
  and Link to another transaction span the full width.
- **Transaction editor:** the amount field no longer repeats the type, and a disabled Save is easier to read.
- **Overview:** Income and expenses starts with the first month that has any, without empty bars before it, and
  Spending by category has an All link to the categories.
- **AI chat:** a short conversation starts at the top instead of the middle of the screen, and the subscriptions
  suggestion is shorter so it fits on one line.

### Upgrading

- Nothing to do. Your server, token and settings are kept.

## 0.4.0 – 2026-12-11

Lampyris can now notify you about upcoming payments, budgets and low balances, offers quick actions on its icon, and
has a five-item bottom bar and a roomier transaction editor.

### New

- **Quick actions:** a long press on the app icon offers New expense, New income and Transfer, and with AI set up also
  Scan a receipt (opens the camera), Dictate (starts dictation) and the chat. The former "New transaction" shortcut,
  also one pinned to the home screen, now opens a new expense.
- **Notifications** (Settings → Notifications, all off until you turn them on): an upcoming subscription payment (on
  the due date, a day or 3 days before), a budget at 80% and when it is exceeded, an account below an amount you set,
  and a daily reminder to add expenses that skips days you already saved something. A tap opens the subscription
  list, the budget or the account; "Check now" shows what applies right away (also in demo mode).
- **Background check:** about every 6 hours and shortly after you save something, only when your server can be
  reached; no notifications between 9 pm and 8 am. Each alert comes once; an unreachable server is not reported.

### Changes

- **Bottom bar:** five items, all with their labels. The AI chat moved from its tab to a sparkle icon on the Overview
  (still shown only with AI set up); closing it and opening it again keeps the conversation.
- **Transaction editor:** the type and the amount come first. Scan receipt and Describe it are one thin row under the
  amount, each opening a sheet (the sentence sheet with the field, dictation and the note on what Google Gemini
  processes), so much more of the form fits on the first screen.
- **Transaction detail:** the category and the budget open their detail.
- **Clearer figures:** Net worth says it is assets minus liabilities, and the Accounts total says it is before
  liabilities. Left to spend notes it comes from budget limits; the Unpaid subscriptions tile is now Still to pay.
  Piggy banks show how many have a target, and the subscriptions summary shows a monthly average.
- **Look and feel:** the selected tab is cyan instead of amber, months in the period picker start with a capital
  letter, an account's role is hidden when it repeats its name, and a payment due within 3 days has an amber chip.
- **Privacy:** notifications show only the kind of alert on the lock screen when the system hides sensitive content,
  and with Hide amounts on they contain no amounts. The About screen describes the background check.
- **Fixes:** amounts in AI chat answers no longer break across lines and use currency symbols (€) instead of codes, and
  the cursor in an empty amount field sits before "0 Kč" instead of on the "K".

### Upgrading

- Nothing else to do. Your server, token and settings are kept.
- Android 13+ asks for the notification permission when you turn the first notification on.
- The AI chat is now the sparkle icon at the top of the Overview.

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
