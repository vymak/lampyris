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

**Android is ahead since 2026-12-23**: the rules marked with ▲ (payments of a subscription nobody linked, prices in a foreign
currency, due payments in days nobody has entered yet, hidden payments that change their key) are not in Lampyris web yet.
Until they are, the monitors of the two apps can differ; the outlook and the fund differ a little through the first two.
`households.txt` has none of these cases, so its results stay the same in both. What belongs to Lampyris Plus is a matter
of the Android app only (`PLUS_NOTES.md`).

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
transfer both are own). A withdrawal whose party is Firefly III's cash account or has no name is left out.

**Withdrawals and transfers**

1. Group by type, party (its id, else `simplifyParty(name)`; a transfer by both ids) and currency.
2. Try the whole group as one series (the table below), unless two of its payments share a day.
3. When that fails, sort the group by amount and cut it into clusters: a payment joins the cluster while it is at most
   2 % above the cluster's SMALLEST amount. A cluster needs at least 4 payments that are at least a quarter of all the
   group's payments between its first and last one: in a shop visited every week some prices repeat by chance. Try each as
   a series; when that fails, as payments **once a month** (below) with at least 5 months, at most 10 days off, a spread of
   2 %, and none left over (one that was late once).
4. Join prices: going through the found clusters by their first payment, a series goes on with the payment of the group
   nearest to its next date (at most 5 days from it, costing from half to twice the last one), again and again. A cluster
   used up this way is no series of its own. So one of two services of a merchant can get dearer.
5. A withdrawal group in which nothing was found and whose party has a number in its name ("SPOTIFY P1234") is put
   together with the others of the same name without numbers, and steps 2 to 4 are tried on them.

**Deposits** (incomes come late, early and with bonuses in between; losing one makes the outlook worthless)

1. Group by party and currency; without a party (or from the cash account) by the description without numbers.
2. Try the whole group, then each kind of payment in it: sorted by amount, a new kind begins where an amount is more than
   1.35 times the one before it (a salary, an allowance, a bonus).
3. Try means: a series by the table; else **once a month** with at least 3 months, at most 12 days off, a spread of 35 %,
   again and again on what is left (an advance and the rest of a salary); else exactly two payments 20 to 45 days apart of
   which the larger is at most 1.35 times the smaller (the user or the job has just started).
4. What was found has to explain at least 70 % of all the group has sent. Otherwise the group counts **by months**: the sums
   of the last months (at most 6) from its first payment to its last one, empty ones too. At least 2 and three quarters
   of them have to be paid, with at most 1.34 payments in a paid one (several scattered over a month have no day). A
   running month with less than the lower median of the others is left out when there are more than 2; of exactly 2 sums the
   larger is at most twice the smaller. Expected is the lower median of the sums, the day the lower median of the days of
   the largest payment of each month, the next date that day of the month after the last payment. When that fails too,
   nothing of the group is regular and it counts on average.
5. The deposits left over are grouped by the description without numbers and tried the same way (a payer whose name
   differs every month), unless step 1 already had that group.

**Once a month**: for each day of the month 1–31 the payments within the spread of the lower median amount are put to the
month whose such day (clamped) is nearest (a tie: the earlier month), when it is near enough; of several in a month the one
closest to the median amount stays. The months have to be at least three quarters of those from the first to the last one.
The day with the most months wins, then the one with the smallest average distance, then the earlier. The result is a
monthly series with this typical day.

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
- Amounts are regular when
  - all are one price: no neighbouring pair (by date) differs by more than 2 % of the earlier amount;
  - or, with at least 4 payments (quarterly and half-yearly: 3), one of these: only one neighbouring pair differs (the price
    changed once, by however much); weekly and every 2 weeks `(max - min) / median <= 0.10`; the others at least 75 % of
    the payments within 25 % of the lower median. Three different purchases a month apart happen by chance;
  - two yearly payments: 355 to 376 days apart and at most 15 % of the earlier one different, nothing else.

**Next date.** Weekly and every 2 weeks: last payment + 7 or 14 days. Others: the typical day of the month is the most
frequent one (a tie: the one used last); the last payment's nominal date is the typical day (clamped to the month's
length) nearest to it in its own, the previous or the next month (a tie: the earlier); the next date is that month
+ 1, 3, 6 or 12 months on the typical day, clamped. Further dates continue the same way.

**Active** while `asOf <= next + grace`. An inactive series has ended: it is never shown or projected, but its payments
still do not count as usual spending.

**Expected amount**: the last amount when the last two differ by at most 2 % of the earlier one or when there is a price
change (2.2), else the lower median of the last 6.

**Deviation**: 0 while the last two amounts are the same or after a price change, else the sample standard deviation of the
last 6 amounts (of an income by months: of its sums).

**Key** (for hiding a series): the group key, for a cluster followed by `|` and its smallest amount rounded DOWN to whole
units.

### 2.2 Price change

For the payments of a series, or of a subscription (2.3, in the currency of the last one), sorted by date. "Same" means a difference of at most 2 % of the earlier amount.

- Walk back from the last payment while payments are the same as the last one. The payment before them is the old price.
- The old price has to be steady: the one before it exists and is the same (for a payment at most once a year one is
  enough).
- The first payment with the new price is at most 90 days before `asOf`.
- Result: old and new amount, the day of the first new payment, and per year `(new - old) × payments per year` (for a
  subscription `monthlyCost(1) × 12`).
- ▲ **Foreign prices**: when the last payment has a foreign amount and at least the last three (or all, when there are
  fewer) have one in the same currency, those are compared instead and the change is told in that currency. A moving
  exchange rate is no new price.
- ▲ **A price that moves by itself**: when the last two payments with the old price differ at all (a rate the import did not
  say, consumption), a change of at most 10 % is no news. The monitor leaves it out; the expected amount counts with it.

### 2.3 The list of regular payments

One list for the outlook, the emergency fund and the monitor, in this order of preference, so nothing counts twice:

1. **Recurrences**: running ones (active and not finished), of type withdrawal, deposit or transfer. Dates from
   `scheduleDates` up to the end date, or those the server lists when the app cannot read the rule; amount = the sum of its
   transactions. A limited number of repetitions counts the transactions that exist, not the dates from the first one (a
   pause, a deleted payment and a moved first date make them differ), so after today only as many dates come as are left:
   - without a server: the limit minus `Recurrence.createdOccurrences`;
   - with a server, which does not say how many it has made: the dates are counted from the first one, and those it lists
     itself (cut to the number left, 5 dates or 9 of a daily repetition) come on top. After a pause the dates beyond its
     list are missing. Guessing the number from the length of the list was tried and was worse: the list also leaves out
     what lies before the first date.

   Without a server dates up to today, which only the look back asks about, count without the limit, and an occurrence that
   has its transaction is due on the day this one is dated on: one made early is over, or it falls together with the
   payment entered ahead.
2. **Subscriptions**: active, not ended, not linked from a recurrence of point 1 (`subscriptionId`). Their payments are the
   withdrawals with their `subscriptionId` and ▲ those nobody linked (below). Amount: the last
   payment's by 2.1 "Expected amount", without payments the average of minimum and maximum. Own account: the source of the
   last payment, null without one.
3. **Found series**: active ones, unless they belong to
   - a subscription: more than half of the payments have a `subscriptionId`, or `sameParty(subscription name, party)` or
     `sameParty(subscription name, last description)` holds for any subscription, active or not;
   - a running recurrence of the same type with the same party (id or `sameParty` of the names; for a transfer both ids).

▲ **Payments of a subscription nobody linked.** Firefly III links payments with a rule, usually one that takes only the old
price, so the first dearer payment is not linked and looked like a missing one. After the first linked payment, each due
date no linked payment settles may take an unlinked withdrawal of the same merchant (id or `sameParty` of the names) and
currency that costs from half to twice the linked payment before it:

- Only running subscriptions take payments. What goes on at the merchant of an ended one is something else.
- What was paid at the merchant at least twice for one price also in the periods with a linked payment is another service
  and is never taken (to the cent when that one has a fixed price).
- One payment settles one date, of all subscriptions together (two contracts at one insurance company are due on one day).
  The distance of a pair is the difference of the price as a part of it plus the days off as a part of the period. The
  nearest pairs go first, then two pairs swap their payments while that lowers the sum (both contracts got dearer by a tenth).
- **Nothing else is bought there** (all the merchant's withdrawals of the last 120 days are payments of subscriptions): the
  day may be up to half a period off, as with linked payments, but the distance is at most 0.75.
- **Otherwise** at most 5 days (15 when paid less often than monthly) from the usual day: the due date plus the median delay
  of the last 6 linked payments. The amounts then count as a price only when the last two taken are the same.

These payments settle the date and are no usual spending.

▲ **A series belongs to a subscription** (point 3) also when its last payment is linked to or taken by a running one: a new
rule does not link the older payments. A running subscription without any payment gets those of the found withdrawal series
it was made for: as often, the expected amount from its minimum to its maximum, the next date at most 5 days from one of
its own. Otherwise a rent just added under another name would count twice.

**Unsettled dates** of a subscription in a range: its `occurrences` that no payment settles by `settledOccurrences`. Only
the payments from 45 days before the range on are looked at, and a payment more than half a period away from the nearest
expected date settles nothing (it is from before the subscription's first date, e.g. of one just added in the monitor).

### 2.4 Payment monitor

Only withdrawals. Three sections, hidden when empty:

1. **Price changes** (2.2) of subscriptions and found series; dearer ones first, then by the yearly difference.
2. **Missing**: a subscription with at least one payment in the history and an unsettled date from `today - 35` to
   `today - 4` that lies after its last payment (a later payment means the missed one is history); a found series whose
   next date is 4 or more days ago and which is still active. Shows the latest such date and the
   last amount paid (of a series the expected one). ▲ The 4 days count
   from the due date plus the median delay of the last 6 linked payments (never less than the due date): some are always
   charged a week later. Only when a payment due that day would be known by now: the
   account that pays it has a transaction at least 2 days later, or any account one at least 7 days later. Otherwise the
   monitor says from which day on payments cannot be judged, and never that everything is fine: somebody who imports a
   statement once a month has not missed a payment.
3. **Not among subscriptions**: the found series of 2.3, by yearly cost. "Add" opens the subscription editor filled in
   with the party, the expected amount, the next date and the frequency (every 2 weeks = weekly, every 2); nothing is
   written until it is saved there. "Hide" keeps the key on the device, per data source; "Hidden (n)" shows and restores
   them. Signing out forgets them.

A hidden series disappears from all three sections, but still counts in the total, the emergency fund and the outlook.
▲ One more purchase can split the payments of a merchant by amount or join them again, which changes the key (2.1). So a
hidden merchant hides also its parts, and a hidden part the whole merchant once it is one series.

Above them the total: yearly cost of all regular withdrawals of 2.3 in the primary currency, and per month.

**How good it is** (Android `MonitorAccuracyTest`, 400 made-up households with a known truth: rents, services with and
without a subscription, linked by a rule that takes only the old price, charged from 5 days before to two weeks after the
due date, prices abroad with a moving rate that is not always told, two services of one merchant, merchants where other
things are bought too, statements imported late):

| | now | before the ▲ rules, on easier households |
|---|---|---|
| "went up in price" is true | 99 % | 78 % |
| of those that went up it finds | 97 % | 52 % |
| "did not come" is true | 98 % | 15 % |
| of those that did not come it finds | 97 % | 98 % |

Made-up households prove no more than that the rules work on what they contain. Measure again after every change.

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
- **What is not regular**: entries up to `asOf` that belong to no regular payment (no `subscriptionId`, not in any series of
  2.1, active or ended, not of any recurrence, active or not: same type and party), by week. Weeks are 7 days long and go
  back from `asOf`: as many whole ones as fit since the accounts are really used, at most 52; entries before them are
  ignored. Fewer than 8: "not enough history", no outlook.
  - **Really used** since the first withdrawal, deposit or transfer with a non-zero effect on the scope after the last long
    silence: more than 42 days without one, at least 5 of them later, and more than 4 times their average spacing. An
    opening balance does not count. Otherwise two months of life after an old opening balance would be spread over a year of
    empty weeks, whose usual spending is then 0.
  - Spending `S`: withdrawals and transfers by `-effect` (a transfer into the scope lowers it). Income `I`: deposits.
  - **Usual spending**: the average of `S` clamped to `[Q1 - 1.5 IQR, Q3 + 1.5 IQR]` (quartiles by linear interpolation at
    `(n - 1) × p`).
  - **One-off expenses**: the average of what is above that range, of one week at most 4 × usual spending. When usual spending
    is 0 (most weeks are quiet) the limit is the upper edge of the usual range of the weeks with an expense, with at least 4. What is above
    even that is shown as left out: one car must not weigh on a whole year.
  - **Irregular income**: the average of `I`, of one week at most the upper edge of the usual range of the weeks with an
    income when there are at least 4 of them, else 4 × usual spending.
  - `m` = usual spending + one-off expenses - irregular income; `s` = the sample standard deviation of the weeks made of
    the same three parts; `n` = the number of weeks.
- **Events** from `asOf + 1` to the horizon: every date of the regular payments with a non-zero effect on the scope, and the
  payments entered ahead (entries after `asOf`). What is over but unpaid becomes ONE event on `asOf + 1`, marked as late: a
  subscription's unsettled dates from `asOf - 10` to `asOf` after its last payment (none without any payment in the
  history: it may be paid and only not linked), and a found series' next date when it is not after `asOf`. A regular
  date is dropped when a payment entered ahead has the same type and party (or subscription) within 5 days. A payment
  without a known own account counts only in "Everyday accounts"; a single account says how many were left out.
- **Balance** of day `d` (1..horizon): `start + events up to d - m × w`, `w = d / 7`, rounded to the currency's decimals.
  **Range**: ± `1.28 × sqrt(s² × (w + w² / n) + v)`, in floating point and rounded likewise; `w² / n` is how little is known
  about the average itself, `v` the sum of the squared deviations (2.1) of the events up to that day. Meant for 8 of 10 cases; see 4.1 for what was measured.
- **Expected income and spending** until the end: the positive and the negative events and the averages for the whole time.
- **What it says about income** for the everyday accounts: nothing with a regular deposit (2.3) that has a positive effect;
  with irregular income that makes the expected income at least half of the expected spending, that it counts with an
  average; else a warning with a button that opens a new recurring transaction of the type DEPOSIT. The free 7 days take it
  from 30 days: in a single week one rent or one salary would decide it.
- **Lowest point**: the first day with the lowest balance. **Below zero**: the first day the balance is negative, else the
  first day the lower edge of the range is ("could").
- **What if**: an amount and a day; subtracts the amount from that day on. Never stored.
- **How it would have done**: for 30, 60 and 90 days back the same calculation as of that day, with only the entries up to
  it, 30 days ahead, against the real balance 30 days later (the start minus the later effects). Only when the history has
  13 whole weeks before that day. Subscriptions and recurrences are today's.

### 4.1 How good it is

The first version passed all its hand-made examples and still lost most real incomes: 8 of 10 usual forms of a salary (a
bonus or an allowance from the same employer, a week late, no payer in an import) were no series, and an unrecognized
income just vanished while unrecognized spending counted. Since then Lampyris web measures the calculation on made-up
households with a known future (`src/screens/history/households.ts`, `src/screens/outlook/accuracy.test.ts`; 10 ways of
earning, 300 households). Error in months of spending, and how often the range was right:

| After | first version, 400 days of history | now, 400 days | now, 60 days |
|---|---|---|---|
| 30 days | 0.70, 24 % | 0.34, 75 % | 0.45, 82 % |
| 60 days | 1.27, 15 % | 0.47, 70 % | 0.70, 81 % |
| 90 days | 2.01, 19 % | 0.59, 71 % | 0.92, 84 % |

(The first version was measured on 8 of the ways; without invoices, advances and freelancers the error now is 0.21 after 30
days.)

Weak spots: invoices and freelance work (error about 1 after 90 days), payments seen only once (a yearly insurance in the first
year), and a salary that moves around the last day. The payment monitor found all regular payments of these households
and one wrong in about 30 of them (before: more than one in each). Real data differ; measure again after every change of
the rules. `app/src/test/resources/outlook/households.txt` holds 12 households with the web's results, which the Android app
has to repeat to the cent.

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
9. Weekly spending 1000, 1200, 1100, 900, 1300, 1000, 1100, 9000: Q1 1000, Q3 1225, upper bound 1562.5 → usual spending
   1145.3125, one-off expenses 4581.25 / 8 = 572.65625, left out 2856.25.
10. Start 10000, weekly sums all 700, rent 8000 on day 5, salary 30000 on day 10, horizon 30 → day 5 = 1500, lowest point
    day 9 = 1100, day 10 = 31000, day 30 = 29000, range of zero width.
11. Fund 180000, last 6 months' expenses 30000 on average, regular 18000 → lasts 6.0 months, 10.0 with regular payments
    only; goal 12 with 10000 saved a month → 180000 missing, 18 months.
12. Withdrawals on the 5th of Sep–Nov 900, 2026-12-05 500 → monthly, expected 500, price change 900 → 500 since
    2026-12-05, -4800 a year. And 100 on the 5th of Jun–Aug, 150 on the 5th of Sep–Nov, `asOf` 2026-11-20 → ONE monthly
    series, price change 100 → 150 since 2026-09-05, 600 a year.
13. A monthly subscription with the first date 2027-01-05 and a payment linked to it on 2026-12-05 → the payment settles
    nothing: the outlook counts with 2027-01-05.
14. Weekly spending 1000 in 10 weeks: income 500 and 90000 in two weeks → 450 a week (the second one counts as 4000);
    20000, 30000, 25000 and 25000 in four weeks → 10000 a week.
15. Incomes: salary 41200, 44100, 42800, 43950, 41900 around the 10th of Aug–Dec with an allowance of 1600–1900 on the same
    days and a bonus of 15000 on 2026-11-25 → two series, 1800 and 42800, next 2027-01-10. The same salary without a payer
    ("Mzda 08/2026" …) or with another payer's name every month ("Mzda") → one series. 42000 on the 10th, once on the 17th →
    one series. 42000 and 43000 on 2026-11-10 and 12-10 → a series, 42000 and 9000 → none. 38000 on 07-03, 52000 on 08-21,
    21000 on 09-09, 47000 on 10-30, 33000 on 12-04 → by months, 38000, next 2027-01-09. About 20500 around the 5th and
    25000 around the 21st of Sep–Dec → two series.
16. A shop visited 8 times a month with one equal price a month → no series. Google 199 on the 4th (249 from November) and
    59 on the 20th → 249 with a price change and 59. "SPOTIFY P1000", "P1001" … 199 monthly → one series. 299 on the 5th,
    once on the 13th → one series. 1000 on 2025-12-01 and 1100 on 2026-12-17, or 1300 on 2026-12-02 → none.
17. A real case: an opening balance on 2025-12-31, everyday spending for the last 9 weeks, invoices of 128000 on 2026-11-05 and
    146000 on 2026-12-11 and three small refunds → 8 weeks, a regular income of 128000; the first version had 51 weeks, no
    usual spending and no regular income.
