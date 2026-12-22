# Year in review, payment monitor, emergency fund and balance outlook

Spec shared by the Android app and Lampyris web. Both implement the same rules, and both test suites contain the
examples from the last section, so the two apps give the same numbers for the same data. Everything is computed on the
device from data Firefly III already has; nothing is written and nothing is sent anywhere else.

Firefly III itself will not do forecasting (docs: "What Firefly III is not", *Prediction, forecasting, future
gazing*), because one-off expenses spoil predictions. The outlook therefore shows a range, says which one-off expenses it
left out, and shows how it would have done in the past months.

| Feature | cs / en title | Android package | Web folder | Route |
|---|---|---|---|---|
| Year in review | Rok v číslech / Year in review | `ui/year` | `screens/year` | `YearRoute` / `/year` |
| Payment monitor | Hlídač plateb / Payment monitor | `ui/regular` | `screens/regular` | `RegularRoute` / `/payment-monitor` |
| Emergency fund | Finanční rezerva / Emergency fund | `ui/reserve` | `screens/reserve` | `ReserveRoute` / `/emergency-fund` |
| Balance outlook | Výhled zůstatku / Balance outlook | `ui/outlook` | `screens/outlook` | `OutlookRoute` / `/outlook` |

Shared logic: Android `ui/history` (loader, entries) and `ui/regular/RegularPayments.kt`; web `screens/history` and
`screens/regular/regularPayments.ts`. All four are in More (the year in *Overviews*, the others in *Planning*) and in
the quick search; the payment monitor also opens from the subscriptions screen.

Texts: Android `strings_year.xml`, `strings_regular.xml`, `strings_reserve.xml`, `strings_outlook.xml`, imported into the
web by `tools/import-strings.mjs` (they are NOT in its `OWN_TEXTS`).

## 1. Transaction history

- Range: from `today - 400 days` (a yearly payment appears twice) to `today + 90 days` (payments entered ahead), all
  types, `repository.transactions`. Page 1 first, then the others up to 4 at a time, at most 60 pages, merged with
  `mergePage` in page order.
- More than 60 pages: `complete = false` and the history starts the day AFTER the oldest loaded day (which may be cut).
- Kept in memory only, one per process, for 10 minutes or until `repository.changes` fires (a write, another server,
  sign-out, another language). Concurrent callers share one load. A failed load is not kept.
- An **entry** is one split: date of its group (`date.toLocalDate()`), type, positive amount and currency, foreign
  amount and currency, source and destination id and name, category id and name, subscription id, description, journal and
  group id.
- `effect(entry, accounts, currency)`: minus the amount when the source is in `accounts`, plus when the destination is;
  both can apply. The amount of a side is the split's own amount when its currency is `currency`, else the foreign
  amount when its currency is, else the side counts as zero.

## 2. Regular payments

### 2.1 Series found in the history

Input: entries up to and including `asOf`. Only withdrawals, deposits and transfers. The **party** is the destination
of a withdrawal, the source of a deposit and both accounts of a transfer; the **own account** is the other side (for a
transfer both are own). Entries whose party is Firefly III's cash account or has no name are left out.

1. Group by type, party (its id, else `simplifyParty(name)`; a transfer by both ids) and currency.
2. Try the whole group as one series, unless two of its payments share a day.
3. When that fails, sort the group by amount and cut it into clusters: a payment joins the cluster while it is at most
   2 % above the cluster's SMALLEST amount. Try each cluster (two services of one merchant).

A list of payments sorted by date is a series when all of this holds:

| Frequency | median gap and every gap (days) | one missed payment | at least | per year | grace (days) |
|---|---|---|---|---|---|
| weekly | 6–8 | 12–16 | 6 | 52 | 4 |
| every 2 weeks | 12–16 | 24–32 | 5 | 26 | 6 |
| monthly | 25–36 | 55–67 | 3 | 12 | 12 |
| quarterly | 82–100 | – | 3 | 4 | 20 |
| half-year | 170–195 | – | 3 | 2 | 30 |
| yearly | 345–385 | – | 2 | 1 | 30 |

- The frequency is the one whose range contains the median gap (lower median for an even count). Every gap has to be in
  the range, or in the "one missed payment" range for at most `floor(gaps / 4)` gaps.
- Amounts are regular when one of these holds (a yearly series with two payments: only the last one):
  - one steady price, or one that changed once by however much: going through the payments by date, at most one
    neighbouring pair differs by more than 2 % of the earlier amount;
  - weekly and every 2 weeks: `(max - min) / median <= 0.10`, otherwise regular shopping would pass; the others: at least
    75 % of the payments within 25 % of the median amount (lower median);
  - yearly with two payments: they differ by at most 25 % of the earlier one.

**Next date.** Weekly and every 2 weeks: last payment + 7 or 14 days. Others: the typical day of the month is the most
frequent one (a tie: the one used last); the last payment's nominal date is the typical day (clamped to the month's
length) nearest to it in its own, the previous or the next month (a tie: the earlier); the next date is that month
+ 1, 3, 6 or 12 months on the typical day, clamped. Further dates continue the same way.

**Active** while `asOf <= next + grace`. An inactive series has ended: it is never shown or projected, but its payments
still do not count as usual spending.

**Expected amount**: the last amount when the last two differ by at most 2 % of the earlier one or when there is a price
change (2.2), else the lower median of the last 6.

**Key** (for hiding a series): the group key, for a cluster followed by `|` and its smallest amount rounded DOWN to whole
units.

### 2.2 Price change

For the payments of a series, or of a subscription (every withdrawal with its `subscriptionId`, in the currency of the
last one), sorted by date. "Same" means a difference of at most 2 % of the earlier amount.

- Walk back from the last payment while payments are the same as the last one. The payment before them is the old price.
- The old price has to be steady: the one before it exists and is the same (for a payment at most once a year one is
  enough).
- The first payment with the new price is at most 90 days before `asOf`.
- Result: old and new amount, the day of the first new payment, and per year `(new - old) × payments per year` (for a
  subscription `monthlyCost(1) × 12`).

### 2.3 The list of regular payments

One list for the outlook, the emergency fund and the monitor, in this order of preference, so nothing counts twice:

1. **Recurrences**: running ones (active and not finished), of type withdrawal, deposit or transfer. Dates from
   `scheduleDates` (limited by the end date and by the number of repetitions counted from the first date), or those the
   server lists when the app cannot read the rule; amount = the sum of its transactions.
2. **Subscriptions**: active, not ended, not linked from a recurrence of point 1 (`subscriptionId`). Amount: the last
   payment's by 2.1 "Expected amount", without payments the average of minimum and maximum. Own account: the source of the
   last payment, null without one.
3. **Found series**: active ones, unless they belong to
   - a subscription: more than half of the payments have a `subscriptionId`, or `sameParty(subscription name, party)` or
     `sameParty(subscription name, last description)` holds for any subscription, active or not;
   - a running recurrence of the same type with the same party (id or `sameParty` of the names; for a transfer both ids).

**Unsettled dates** of a subscription in a range: its `occurrences` that no payment settles by `settledOccurrences`. Only
the payments from 45 days before the range on are looked at, and a payment more than half a period away from the nearest
expected date settles nothing (it is from before the subscription's first date, e.g. of one just added in the monitor).

### 2.4 Payment monitor

Only withdrawals. Three sections, hidden when empty:

1. **Price changes** (2.2) of subscriptions and found series; dearer ones first, then by the yearly difference.
2. **Missing**: a subscription with at least one payment in the history and an unsettled date from `today - 35` to
   `today - 4` that lies after its last payment (a later payment means the missed one is history); a found series whose
   next date is 4 or more days ago and which is still active. Shows the latest such date and the
   last amount paid (of a series the expected one).
3. **Not among subscriptions**: the found series of 2.3, by yearly cost. "Add" opens the subscription editor filled in
   with the party, the expected amount, the next date and the frequency (every 2 weeks = weekly, every 2); nothing is
   written until it is saved there. "Hide" keeps the key on the device, per data source; "Hidden (n)" shows and restores
   them. Signing out forgets them.

A hidden series disappears from all three sections, but still counts in the total, the emergency fund and the outlook.

Above them the total: yearly cost of all regular withdrawals of 2.3 in the primary currency, and per month.

## 3. Emergency fund

- **Accounts**: active asset accounts in the primary currency that count into net worth, each `balance - virtualBalance`.
  All are ticked at first; the unticked ones are kept on the device per data source.
- **Months**: the 12 whole months before the running one from `incomeExpenseHistory(MONTH)`, the series in the primary
  currency; months before the first one with any money do not count (`countedMonths`). Without a counted month or without
  any expenses in the last 6 there is an empty state.
- **Expenses a month**: the average of the last 6 counted months. **Lasts** = fund / that, one decimal, not below 0.
- **Regular part**: the monthly cost of the regular withdrawals of 2.3 in the primary currency (amount × per year / 12),
  at most the expenses a month. "With regular payments only" = fund / that.
- **Savings rate** per month: `(income - expenses) / income`, none without income. Over all counted months: from the sums.
- **Goal** 3, 6 or 12 months (6 at first, kept on the device): missing = goal × expenses - fund. Reached at 0 or less.
  Else months to go = `ceil(missing / average monthly saving of the last 6 counted months)`, or "not growing" when that
  saving is not positive.

## 4. Balance outlook

- **Scope**: "Everyday accounts" (active asset accounts in the primary currency that count into net worth, without the
  role `savingAsset`; when none is left, with it) or one active asset account in its own currency. The start is the sum of
  `balance - virtualBalance`. **Horizon** 30, 60 or 90 days (30 at first).
- **Usual spending**: entries up to `asOf` that belong to no regular payment (no `subscriptionId`, not in any series of
  2.1, active or ended, not of any recurrence, active or not: same type and party): withdrawals and transfers count by
  `-effect`, so a transfer into the scope lowers it; irregular deposits are ignored. Weeks are 7 days long and go back from
  `asOf`: as many whole ones as fit since the first entry with a non-zero effect on the scope, at most 26; entries before
  them are ignored. Fewer than 13: "not enough history", no outlook. With less a monthly salary has only two payments and
  is no series yet, so the outlook would fall far below zero (the demo: -16 157 instead of 41 687).
  - Weekly sums are clamped to `[Q1 - 1.5 IQR, Q3 + 1.5 IQR]` (quartiles by linear interpolation at `(n - 1) × p`).
    What was cut above is shown as the one-off expenses left out.
  - `m` = their average, `s` = their sample standard deviation.
- **Events** from `asOf + 1` to the horizon: every date of the regular payments with a non-zero effect on the scope, and the
  payments entered ahead (entries after `asOf`). What is over but unpaid becomes ONE event on `asOf + 1`, marked as late: a
  subscription's unsettled dates from `asOf - 10` to `asOf` after its last payment (none without any payment in the
  history: it may be paid and only not linked), and a found series' next date when it is not after `asOf`. A regular
  date is dropped when a payment entered ahead has the same type and party (or subscription) within 5 days. A payment
  without a known own account counts only in "Everyday accounts"; a single account says how many were left out.
- **Balance** of day `d` (1..horizon): `start + events up to d - m × d / 7`, rounded to the currency's decimals.
  **Range**: ± `1.28 × s × sqrt(d / 7)` (about 8 of 10 cases), an estimate computed in floating point and rounded likewise.
- **Lowest point**: the first day with the lowest balance. **Below zero**: the first day the balance is negative, else the
  first day the lower edge of the range is ("could").
- **What if**: an amount and a day; subtracts the amount from that day on. Never stored.
- **How it would have done**: for 30, 60 and 90 days back the same calculation as of that day, with only the entries up to
  it, 30 days ahead, against the real balance 30 days later (the start minus the later effects). Only when the history has
  13 whole weeks before that day. Subscriptions and recurrences are today's.

## 5. Year in review

- Years from the running one back; opens on the running one, in January and February on the last one. The range ends today
  in the running year. The comparison is the same range a year earlier (29 February becomes the 28th).
- From the server: `incomeExpenseHistory(MONTH)`, `expensesByCategory` and `expensesByCounterparty` of the range,
  the first two also of the year before; net worth from `summary` of the last day before the year and of the last day of
  the range. Only the primary currency; others are named in a note.
- From the history (1) when it covers the range, else its own load: transactions (groups) in the range, the most
  expensive payment (withdrawal group), the most expensive day (both in the primary currency, a tie: the earlier), the
  most visited merchant (withdrawal groups, at least 3, not the cash account; a tie: the larger sum), the weekday with the
  most withdrawal groups (a tie: the earlier in the week), days without spending and the longest run of them (from the
  first entry of the range on), expenses per day (over the same days), payments of subscriptions. Incomplete history:
  these are left out with a note.
- Months with data count from the first one with money. The dearest and the cheapest month are shown from 3 whole months.
- Movers: the category with the largest increase and the one with the largest decrease against the year before, only
  when the year before has data. Expenses without a category are no category, here and on the picture.
- **Picture for sharing**, 1080 × 1350 px: never an amount, an account or a merchant. Year, the savings rate when it is
  positive, the number of transactions, days without spending, the largest category with its share, the busiest weekday,
  "Lampyris · www.lampyris.app". It is made on the device and goes only where the user sends it.

## 6. Examples (in both test suites)

Amounts in CZK. `asOf` = 2026-12-22 unless given.

1. Netflix, withdrawals on the 5th: Aug–Oct 199, Nov 5 and Dec 5 239 → monthly, next 2027-01-05, expected 239, price change
   199 → 239 since 2026-11-05, 480 a year.
2. The same with 199, 205, 211, 218, 239 → monthly (within 25 % of the median 211), no price change, expected 211.
3. Salary, deposits 2026-09-15, 10-15, 11-16 (weekend), 12-15 of 42000, 42000, 42000, 43500 → monthly, typical day 15, next
   2027-01-15.
4. Paid on 2026-09-30, 10-31, 11-30: gaps 31 and 30; typical day 30 → next 2026-12-30.
5. A shop every Saturday from 2026-10-31 to 2026-12-19 with 640, 1210, 380, 905, 1500, 720, 1100, 560 → no series.
6. One merchant, on the 3rd and the 17th of Sep–Dec with 59 and 129 → two monthly series, keys ending `|59` and `|129`.
7. Insurance 2025-12-10 4800 and 2026-12-09 5400 → yearly (gap 364), next 2027-12-09, price change 600 a year.
8. Monthly on the 1st, last payment 2026-12-01, `asOf` 2027-01-05 → next 2027-01-01, late by 4 days, missing; `asOf`
   2027-01-14 → ended.
9. Weekly sums 1000, 1200, 1100, 900, 1300, 1000, 1100, 9000: Q1 1000, Q3 1225, upper bound 1562.5 → clamped average
   1145.3125, left out 7437.5.
10. Start 10000, weekly sums all 700, rent 8000 on day 5, salary 30000 on day 10, horizon 30 → day 5 = 1500, lowest point
    day 9 = 1100, day 10 = 31000, day 30 = 29000, range of zero width.
11. Fund 180000, last 6 months' expenses 30000 on average, regular 18000 → lasts 6.0 months, 10.0 with regular payments
    only; goal 12 with 10000 saved a month → 180000 missing, 18 months.
12. Withdrawals 2026-10-05 900, 2026-11-05 900, 2026-12-05 500 → monthly, expected 500, price change 900 → 500 since
    2026-12-05, -4800 a year. And 100 on the 5th of Jun–Aug, 150 on the 5th of Sep–Nov, `asOf` 2026-11-20 → ONE monthly
    series, price change 100 → 150 since 2026-09-05, 600 a year.
13. A monthly subscription with the first date 2027-01-05 and a payment linked to it on 2026-12-05 → the payment settles
    nothing: the outlook counts with 2027-01-05.
