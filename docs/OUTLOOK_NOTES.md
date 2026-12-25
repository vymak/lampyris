# Year in review, payment monitor, emergency fund and balance outlook

Spec shared by the Android app and Lampyris web. Both implement these rules, and both test suites contain the examples from
the last section, so the two apps give the same numbers for the same data, except where they differ on purpose ("Where the two
apps differ" at the end of section 2). Everything is computed on the device from data Firefly III already has; nothing is
written and nothing is sent anywhere else.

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

The rules marked with ▲ (payments of a subscription nobody linked, prices in a foreign currency, due payments in days nobody
has entered yet, hidden payments that change their key) came with Android 0.20.0; Lampyris web has them since its sync with
that version, not in 0.14.0. The rules marked with ◆ (which days are known, splits, what is one payment and what is not,
payments entered ahead) came after Android 0.20.0; Lampyris web has them since December 2026 and lists in its `ANDROID_SYNC.md`
where it differs. `households.txt` has none of these cases, so its results are the same in both. What belongs to Lampyris Plus
is a matter of the Android app only (`PLUS_NOTES.md`).

## 1. Transaction history

- Range: from `today - 400 days` (a yearly payment appears twice) to `today + 90 days` (payments entered ahead), all
  types, `repository.transactions`. Page 1 first, then the others up to 4 at a time, at most 60 pages, merged with
  `mergePage` in page order.
- More than 60 pages: `complete = false` and the history starts the day AFTER the oldest loaded day (which may be cut).
- Kept in memory only, one per process, for 10 minutes or until `repository.changes` fires (a write, another server,
  sign-out, another language). Concurrent callers share one load. A failed load is not kept.
- An **entry** is one split: date of its group (`date.toLocalDate()`), type, positive amount and currency, foreign
  amount and currency, what it counts for where Firefly III converts to the primary currency (`inPrimary`), source and
  destination id and name and whether each is a liability (a loan, a debt, a mortgage), category id and name, subscription id,
  description, journal and group id.
- `effect(entry, accounts, currency)`: minus the amount when the source is in `accounts`, plus when the destination is;
  both can apply. The amount of a side is the split's own amount when its currency is `currency`, else the foreign
  amount when its currency is, else the side counts as zero.

### 1.1 ◆ Until when transactions are known

Somebody who imports a statement once a month has not missed the payments of this month, has not stopped paying the rent and
has not stopped spending. So every calculation asks for each own account until when it is known (`KnownUntil`).

- An account **is really used** when it has withdrawals or deposits on at least 5 of the 56 days before its last one. When
  another account has one more than 7 days after that last one, only those that are no regular payment (2.3) count: a rent
  or lessons that stop say that they have ended, not that a statement is missing. What a recurring transaction has made
  (2.3) never counts.
- **Evidence.** When any account is really used, neither transfers, which may come from the statement of the other
  account, nor what recurring transactions have made say that something was entered: a server makes these on its own. When
  none is, everything counts. A corrected balance counts always, because it is right on that day. The last day of an
  account is that of its last evidence.
- A really used account **is behind** when its last day is more than 7 days ago and more than 4 times its usual spacing
  (these up to 56 days, but at least 28, divided by the days with a payment); 6 times beside another account that goes on,
  because a card may just be out of use for a while. Then it is known until its last day, else until today.
- Beside another account that goes on it is behind also when its **regular payments are missing together**, however few
  purchases it has: two series (2.1) of different payees or payers whose next date is after the last day have not come, 2 days
  after the second one, but more than 7 days after the last day at least. They have to be a deposit and a withdrawal, or the
  account has three or more payees with a series that goes on: one contract that stops has ended, but the rent and the salary
  never end at once. The payments of a flat somebody leaves end one after another, so what is missing has to be more money than
  the series that had stopped (next date 2 to 28 days before the last payment). What a server makes itself is not waited for.
- Never behind, only quiet, is an account that
  - was **left**: more than half of the money of its last 56 days, and at least half of its regular withdrawals, is of series
    that have at least 2 payments from it and their last one from another account after that day. One service moved to another
    card says nothing about the rent and the salary, and the salary often moves some months before the rent;
  - has **no money** (balance without the virtual one is 0, no credit card, which has nothing on it after every repayment; the
    outlook and the fund know it, the monitor does not);
  - is **closed**: another really used account has gone on for more than 45 days (a statement comes every month).
- A payment due on day `d` **would be known by now** when its account has evidence on `d + 2` or later (a weekend moves a
  payment), or, unless the account is behind, when any account has it on `d + 7` or later.
- For the look back (4) every day is known.

## 2. Regular payments

◆ **Whole payments.** Everything in this section works with payments, not splits. The splits of one transaction with the same
type, currency, own account and subscription are one payment: those linked to a subscription whatever their party, the others
when they have the same one (on the cash account also the same description without numbers). Amounts and foreign amounts add up,
the name is that of the largest split, the journal id that of the last one. They stay apart for incomes: a salary and a bonus are
two kinds of them. More than 8 splits to one party are a receipt entered by its items and always one payment.

**The user keeps them** as contracts that are only paid at once when they are not linked, and one split has the party and the
price of what a recurrence sends to one payee (2.3), or each has the price of some running subscription without any payment. They
are kept together when all of them have such a price. Such prices of subscriptions say nothing when a recurrence to that payee is
nearer to the whole than to any split.

**What was only bought with a bill** is told by up to 12 payments to the same party before it, the nearest first (of the first
ones by those after it), also by those linked to a subscription when no split here is linked. Amounts are the same up to 2 %.

1. A split that was the whole payment the last time its price was paid, and that has been there at least as often as the others,
   is the bill, unless all splits together have cost the same as often. What was paid more than once goes first. An operator sells
   covers too and a landlord gets the energies, so the very last payment alone says little. When that payment had a few crowns
   more, the price has to have come alone more often than not.
2. Otherwise splits are left out while the bill has more of them than the last one with a split for the same price and the rest
   costs more nearly what that one did. A part that was divided stays.
3. When nothing is left out, but the last two payments with the same splits have one price and something for more than twice as
   much came instead of the missing part (and for more than a quarter of the rest), that is a settlement and no new price: the
   payment costs what the last one did, or only its own splits when the missing part is at most a tenth of them.
4. What would be left out is a part of the bill all the same when it goes on: the next payment with the bill has as many splits,
   and all of them cost the same, or the others are called the same (otherwise than the bill) for at most 4 times more or less, or
   the next two have others from half to twice as much. Energies are never the same, but a cover may be bought a month after a
   phone.

What is left out is no payment of a subscription, has no rhythm and is usual spending, unless its price is paid there alone too.

**A fixed price with something else beside it each time.** When the payments to a party do not repeat (2.1), but one split of each
does, for the most frequent price (in at least half of those with several splits; of the others the nearest one), only that split
is the payment. Not when the user keeps all of them together.

A `subscriptionId` that no subscription has is no link: a server keeps it on the payments of a deleted one.

**Parts nobody linked.** A rule looks at every split by itself, so when one gets dearer it may take only the others, or none.
So the payments of the running subscriptions that have had a linked split on a bill with others are completed before the splits
are put together, transaction by transaction from the oldest one. The aim is to do nothing where no link is missing.

A **part** of the payments of a subscription is what goes to the same party for from half to twice the price of the last
time, payment after payment. It has a **place** in the next one when it was linked (or completed) in more than half of the
payments since it was first on the bill, linked or not, and at least twice (of what is paid less often than every 45 days
once is enough when that was every payment so far). What was linked once by chance, a purchase or a part of every third
month has none. A part that does not come keeps its place for 3 periods, but after more than 1.5 only for the same price
(2 %).

The splits of one transaction and all places are paired by the smallest distance (2.3): the difference of the price as a part
of it, what costs the same (2 %) first. Before all others go

- the linked splits. Not when they are more than 25 % off, because the rule may have taken a purchase too: then they go by the
  price like the others, and are new parts when it is not from half to twice. Nor when the place is of a part that was only
  completed the last time and another split costs the same as that;
- what nobody had linked on the last bill (transaction) and on one of the two before it: it stays what it is. What was on two of
  the last bills has one place, for its later price.

There are also places for what nobody had linked on the last bill only; for the parts of other subscriptions whose last
payment was on the same bill, when they **wait** for the next one (no linked payment is less than half a period away, and
the payment before was 1 to 3 periods ago); and for what the user keeps by itself: a running recurrence with a single
split, unless it has made a payment for its price less than half a period away, and a running subscription without any
payment for a price in its range (2 %), both by the price and the days from their date as a part of the period (half of it when
there is none). Only a fixed price says what such a subscription costs, else it has to be called like the payee or the split: a
wide range has the dearer services of the landlord too. And no other transaction has paid its price within 5 days of its date.

When all parts go up a lot at once, the new price of a smaller one may be nearer to the old price of a larger one. A split that is
left while the subscription has an empty place gets one: the others move, the shortest way altogether, when on average they are
less than half of their price further off then. What costs the same as before (2 %) does not move.

- **Some split of the transaction is linked** to the subscription: the splits in its places are linked to it too, when
  they are in the same currency.
- **None is linked:** the whole transaction is its payment or nothing of it. It is when the subscription waits, all parts
  of the payment before have their splits (when one has none, it has ended if all others cost the same as before), at least two
  things from the last bill are there again, linked or not, the sum and the day fit as in 2.3 (at most 5 days off, or
  further with the price at most 0.55), and no other splits for the same payees would bring the sum nearer to the usual
  one (then a part may have been divided). Of all such transactions less than half a period away and all such bills the
  nearest ones belong together, also those of another flat or contract nobody has linked: what looked like this bill
  around the last one is expected again a period later. Contracts kept by themselves as subscriptions with one split have
  their places here too.

A split linked this way is a part of the payment whatever it costs: when what is said of a purchase on the bill above would leave
it out, all splits stay together. Payments entered ahead are completed in the same way.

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
   nearest to its next date (at most 5 days from it, costing from half to twice the last one), again and again, ◆ but not
   with one of another found series that began before: what another service has always cost is no new price. A cluster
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

**Active** while `asOf <= next + grace`, ◆ and also after it until the days up to `next + grace` are known (1.1): the own
account has a transaction on that day or later, or, unless it is behind, any account 5 days later. An inactive series has
ended: it is never shown or projected, but its payments still do not count as usual spending.

**Expected amount**: the last amount when the last two differ by at most 2 % of the earlier one or when there is a price
change (2.2), else the lower median of the last 6. ◆ Of these only those since the payment has had as many splits as the last one
count, when there are at least two: heating that comes with the rent since October is in the price from November.

◆ An income that comes once for quite another price (more than 10 %) after a steady one is not the expected amount and no
price change yet: a bonus is in it, or a part is missing. It is when it comes again.

◆ **Twice a month is not every two weeks.** A series of every 2 weeks that took more than 2 days longer than 14 days each, and
whose payments all lie within 3 days of two days of the month, with at least 3 on each, is two monthly ones (keys with `|` and
the smallest amount, as for a cluster, then `|` and the day): two contracts, or two wages, for much the same price half a month
apart. What really comes every two weeks moves through the month.

**Deviation**: 0 while the last two amounts are the same or after a price change, else the sample standard deviation of the
last 6 amounts (of an income by months: of its sums).

**Key** (for hiding a series): the group key, for a cluster followed by `|` and its smallest amount rounded DOWN to whole
units.

### 2.2 Price change

For the payments of a series, or of a subscription (2.3, in the currency of the last one), sorted by date. "Same" means a
difference of at most 2 % of the earlier amount.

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
2. **Subscriptions**: active, not ended, ◆ not the same payment as a recurrence of point 1 (below). Their payments are the
   withdrawals with their `subscriptionId` and ▲ those nobody linked (below). Amount: the last payment's by 2.1 "Expected
   amount", without payments the average of minimum and maximum. Own account: the source of the last payment, null without
   one. ◆ Dates: those of the subscription plus the median delay of the last 6 payments (0 when they come at most 5 days
   sooner), without those a payment entered ahead and linked to it settles; of one that takes a series (below) everything is from the series. ◆ One that was paid and then not for more
   than 3.5 periods (6.5 weekly, 5.5 every 2 weeks), all of them known (1.1), has ended although the user has left it on:
   it costs nothing and owns no series. A payment that goes on elsewhere needs as many payments to be found there.
3. **Found series**: active ones, ◆ unless they are the payment of one of the above or of something that is over (below).

◆ **The foreign amount** of an expected payment is that of the last payment for the same amount, else the last one's in
proportion. A transfer between currencies would otherwise have no effect on the other account.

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

◆ **A series is the payment of a running subscription** when its last payment is linked to or taken by it (a new rule does not
link the older ones), or more than half of them are. Otherwise a running subscription takes one of the found withdrawal series
that come about as often (0.8 to 1.25 times: every four weeks looks like every month), all subscriptions together by the smallest
distance (as above):

- **by its name** (`sameParty` with the party or the last description), when the next date is at most 31 days (or half a
  period) from one of its own and the subscription has no payment of its own within half a period of one of the series
  that is not among them: a second SIM card of the same operator is another payment. Either the price is in its range (or
  2 % off), or the subscription has no payment of its own, then on any day; or it is from half to twice its last one, and
  the difference of the price as a part of it and the days as a part of these 31 (or half a period) are together at most
  0.75. In two currencies without a rate the price is not compared;
- **by its day and price**, when it has no payment at all: a date at most 5 days off, and one of these. Otherwise a rent just
  added under another name would count twice.
  - The expected amount is from its minimum to its maximum (or 2 % off).
  - One split of each of the last two payments is: a subscription for the rent only has the services with it. Not when a
    recurrence has made the last payment; then the user keeps all of it already.
  - Two payments of the series in a row were, when it does not begin after the last one: it was made for the price before the last
    rise.

  Not when somebody called like the subscription was paid instead: from half to twice its price for each of its last 3 due dates,
  one of these near (the difference of the price and the days ÷ 31 at most 0.55), hardly anything else, and not stopped since. A
  new contract often begins with a fee or half a month, which is no series yet;
- **as a whole transaction**, when it has no payment at all and the splits go to several payees, each with a series of its own: an
  instalment has the principal for one and the interest for another one. All unlinked splits of a payment together have to be
  nearer to its price than those that fit it alone, none of them may be the payment of another subscription, and the subscription
  is called like one of the series, or two payments in a row have cost what it says.

It then has the price, the account and the days of these payments, until its end date; when they do not come quite as often, the
subscription knows better how often and when. A name goes before any day and price.

◆ **Linked for the first time**, the splits of one transaction for several payees become one payment, called like the largest of
them, and the series of the others would seem to have stopped just before it. So each part of the first such payment is the next
one of the nearest series of its payee, from half to twice its price: at most 5 days (or a sixth of the period) from its next
date, or half a period when the transaction before cost as much altogether.

◆ **Another service of the same payee** may not show beside the payments of a subscription: of two contracts paid on one day the
history takes one for the new price of the other, or finds nothing when they cost about the same. So the unlinked payments to the
payees of subscriptions are looked through once more without those. Such a series is found when at least two payments for about its
price (from half to twice) came within half a period of a payment of the subscription, and it has more payments than the one found
before that ends with the same one. But the payments from before a rule linked them are the subscription's own: a series that
began before its first payment needs at least two later ones for the same price as the one before, or something about like that
first payment paid beside at least half of the early ones, in the same transaction or by itself. It is no other service
when its next payment is the first one of a subscription there: it goes on in that. A running subscription that has no payments
yet, linked or found, may take such a service for its own.

◆ **A series is over** with

- a subscription that was switched off, since the day it was last changed (`updated_at` of a server, kept offline too), or one
  past its end date, when some of its payments were linked to it, or none was, the name, the frequency and the price fit (from
  half to twice when that day is known, else its range) and it was not paid beside the payments of the subscription. When nobody
  knows the day, only payments without a link after linked ones go on;
- a recurrence that is finished, for the same party and price (2 %), since the last date it has made, else its end date.

**The last invoices** may come after that day: one, or two of a monthly payment when both come until the end of the next month (it
ended before the day it is paid on), and after them one settlement for another price than the steady one. Nothing later than 60
days (for an end date somebody has set also half a period). Any other payment says that it goes on. In a look back only what had
ended by then is over.

**Only the same name** says less when the subscription has payments of its own (without a link: those of an ended series of its
name and price): a new rent is called like the old one. Then the series is over only until its first payment after that day,
unless just the merchant has another name now.

What goes on without its subscription, or has only its name (a new rent called like the old one), is a found series.

◆ **What a recurrence sends to one payee** at once is one part of it: a mortgage has two, principal and interest. (Of an
income every transaction is a part, because its splits stay apart.) **It has made** the payments of the same type and
party as a part (id or `sameParty`; for a transfer both ids) for the same price (2 %) on any day, and for each of its
dates the nearest one at most 5 days off (half a period when it comes more often than every 10 days) that costs from half
to twice as much. The cash account stands for everybody without a name: there the description has to be the same (without
numbers), or both the day and the price (of an income a similar one). Other purchases of that party are usual spending.

**After its end** (switched off, or finished) it takes nothing more, and cash only by its description, except as an income. When
such payments go on after the end (at two of the later dates at least and at half of them, not counting what has always come
beside its own), the user pays by hand now, and all of them are usual spending. One that was switched off and has never made
anything has no end; its last 6 dates say the same.

**Before it began** a running one stands for what the user has paid by hand, for from half to twice as much, one payment for each
of the dates it would have had. A payment for its very price goes first. Of the others there have to be fewer since it began, by at
least one in two periods: what goes on beside it is something else, energies beside a garage. While nobody knows that, those called
otherwise than the recurrence, its transactions and the party are something else too, but not incomes and transfers. The day may be
any for an income, and when there are hardly more payments than periods (or 2.5 times as many once two of its dates are over), else
at most 5 days off; at least two of five have to fit, or it is a shop. These payments are no usual spending. Until the first date
they are expected on their usual day, unless the next one is missing for good or the last one belongs to something else.

◆ **A recurrence is the same payment** as a subscription it is linked to, or as one that fits: the party of its last
payment, or without any payment its name against the party, the title or the description; the same currency; as often (0.8
to 1.25 times; a rule the app cannot read says nothing); the price from half to twice; and the day at most 5 days off, or
further (up to half a period) when the difference of the price and the days ÷ 31 are together at most 0.55. Not when they
are two contracts:

- the subscription costs something else, and within 5 days of one of its last 3 payments that party also got just what the
  recurrence says;
- the subscription has payments in the last 130 days (or 1.5 periods when that is longer), and in at least two of their
  periods (or in all when these are fewer) another payment to that party is nearer to the recurrence, by the price as a
  part of it and the days as a part of the period together, or, when the subscription costs something else than the
  recurrence, by the day alone (at most 5 days off): its price may be an old or a new one;
- the subscription has none, but at least two payments near its dates (or as many as the recurrence got) are left when the
  recurrence has got one for each period on its own days; on the same days only those for the price of the subscription
  count;
- the subscription took a series only by its day and price, it is not called like the recurrence, and either the recurrence has
  not made the last payment, or somebody else was paid what the subscription costs on two of its last 3 dates (a shop where the
  sum is never the same is nobody). Unless it costs the same as the recurrence (the middle of a range does) on the same day (1 off
  at most);
- the recurrence has yet to begin, for another price (more than 2 %) and called otherwise than the subscription.

In the same way each part of it is the same payment as a found series, unless its subscription is paid already. For an
income the day does not matter: people write the first. The payments the part has made in the last 1.5 periods decide:
when there are some (none of a subscription, nor for the exact price of another recurrence) and none is in the series, it
is another one; when one is, or when there are none although it was due and the series is the only one of that payee or
comes on its days, the series is its payment for whatever price. Each stands for one at most, the nearest first.

**A salary in parts**: when no income of a payer is about as much as the recurrence (10 %), but the largest of them together are,
it stands for all of these. They come on their days, each for its share of what the recurrence says. Not when the recurrence has
made its payment lately or the payer has another one.

It then replaces them, with two exceptions:

- until its first date (minus half a period) the payment comes as it did, when the recurrence has made nothing yet and no
  other running one that has begun is linked to the same subscription or has made the last payment. What is late counts as
  tomorrow, but in days nobody has entered yet (1.1) as the day it was due;
- when its amount was the steady price before (twice in a row) but the last two payments are another one, that one counts,
  unless the recurrence was changed after the last payment and after the day the server made it, which changes it too
  (`updated_at`; when it is not known: unless it makes these payments itself). One other payment has a bonus or a settlement in it.

◆ **What somebody keeps is taken out of a found series** that is left: when at least 2 of its last 4 payments are of a
subscription above or on the dates of a running recurrence, series are looked for again among the others. One odd wage
among weekly ones would otherwise leave four monthly series beside the recurrence.

**Unsettled dates** of a subscription in a range: its `occurrences` that no payment settles by `settledOccurrences`. Only
the payments from 45 days before the range on are looked at, and a payment more than half a period away from the nearest
expected date settles nothing (it is from before the subscription's first date, e.g. of one just added in the monitor).

### Where the two apps differ

On purpose, because each way is right for other households. Everything else is meant to be the same.

- **Which date a payment is for** (Android `openDates`, web `dueDatesOf`). Android gives each payment to the nearest date and
  expects a subscription that is always paid long before its date on that earlier day. The web takes the last date until the
  payment, or the next one when that is near or usually paid so early, and expects the date the subscription says.
- **A recurrence and a subscription for the same payee** (Android `sameAsSubscriptions`, web `paysOff`). Android takes them for one
  payment for any price from half to twice and also some days apart, unless the history shows two. The web asks for about the same
  day, and for a price the subscription has or had, a small correction, or that the recurrence has made its last payment.

- **An income the user enters** in the outlook, when none is found, is there only in the web. In Android the same button opens a new
  recurring transaction.

### 2.4 Payment monitor

Only withdrawals. Three sections, hidden when empty:

1. **Price changes** (2.2) of subscriptions and found series; dearer ones first, then by the yearly difference.
2. **Missing**: a subscription with at least one payment in the history and an unsettled date from `today - 35` to `today
   - 4` that lies after its last payment (a later payment means the missed one is history); a found series whose next date
   is 4 or more days ago, until the end of its grace time. Shows the latest such date and the last amount paid (of a
   series the expected one). ▲ The 4 days count from the due date plus the median delay of the last 6 linked payments
   (never less than the due date): some are always charged a week later. Only when a payment due that day would be known
   by now (1.1). Otherwise the monitor says from which day on payments cannot be judged, and never that everything is
   fine. The card of the Overview asks on the following days only for the few transactions since the due dates. They do
   not say how often an account is used, so it keeps the really used accounts with their last days and the days they are
   behind from, and what the recurrences make.
3. **Not among subscriptions**: the found series of 2.3, by yearly cost. "Add" opens the subscription editor filled in
   with the party, the expected amount, the next date and the frequency (every 2 weeks = weekly, every 2); nothing is
   written until it is saved there. "Hide" keeps the key on the device, per data source; "Hidden (n)" shows and restores
   them. Signing out forgets them.

A hidden series disappears from all three sections, but still counts in the total, the emergency fund and the outlook.
▲ One more purchase can split the payments of a merchant by amount or join them again, and ◆ what comes every two weeks may turn
out to be two monthly payments. Both change the key (2.1), so a hidden key hides also its parts (their keys begin with it and
`|`), and a hidden part the whole.

Above them the total: yearly cost of all regular withdrawals of 2.3 in the primary currency, and per month. ◆ What is bought on
credit (from a liability, also the interest it charges) and the instalments that pay it off are the same money: when regular
instalments go to that liability, only the larger of the two sums counts, else what was bought.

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

- **Accounts**: active asset accounts that count into net worth, each `balance - virtualBalance` in the primary currency. ◆ Those
  in other currencies count when Firefly III converts them, because then it converts the expenses too, else they are left out and
  the screen says so. (A server that converts has no virtual balance in what it says about these.) All are ticked at first; the
  unticked ones are kept on the device per data source.
- **Months**: the 12 whole months before the running one from `incomeExpenseHistory(MONTH)`, the series in the primary
  currency; months before the first one with any money do not count (`countedMonths`). Without a counted month or without
  any expenses in the last 6 there is an empty state. ◆ Withdrawals from a liability (interest charged to a loan, a purchase on
  credit) are taken off the expenses of their month: nothing has left the accounts, the instalment does.
- **Expenses a month**: the average of the last 6 counted months. **Lasts** = fund / that, one decimal, not below 0.
- **Regular part**: the total of the payment monitor (2.4) / 12, ◆ with the payments in other currencies the server converts, at the
  rate of the last converted payment in them, else of the largest account; a currency without either is named on the screen. At
  most the expenses a month. "With regular payments only" = fund / that.
- **Savings rate** per month: `(income - expenses) / income`, none without income. Over all counted months: from the sums.
- **Goal** 3, 6 or 12 months (6 at first, kept on the device): missing = goal × expenses - fund. Reached at 0 or less.
  Else months to go = `ceil(missing / average monthly saving of the last 6 counted months)`, or "not growing" when that
  saving is not positive.

## 4. Balance outlook

- **Scope**: "Everyday accounts" (active asset accounts in the primary currency that count into net worth, without the
  role `savingAsset`; when none is left, with it) or one active asset account in its own currency. The start is the sum of
  `balance - virtualBalance`. **Horizon** 30, 60 or 90 days (30 at first).
- **What is not regular**: entries up to `asOf` that belong to no regular payment (not of any subscription, not in any
  series of 2.1, active or ended, ◆ not owned by any recurrence, active or not, 2.3), by week. Weeks are 7 days long and
  go back from `asOf`, ◆ those of an account that is behind (1.1) from its last known day: as many whole ones as fit since
  the accounts are really used (up to the earliest of these days, but at least 8), at most 52; entries before them are
  ignored. Fewer than 8 up to the latest of these days: "not enough history", no outlook.
  - **Really used** since the first withdrawal, deposit or transfer with a non-zero effect on the scope after the last long
    silence: more than 42 days without one, at least 5 of them later, and more than 4 times their average spacing. An
    opening balance does not count. Otherwise two months of life after an old opening balance would be spread over a year of
    empty weeks, whose usual spending is then 0.
  - Spending `S`: withdrawals and transfers by `-effect` (a transfer into the scope lowers it). Income `I`: deposits.
  - **Usual spending**: the average of `S` clamped to `[Q1 - 1.5 IQR, Q3 + 1.5 IQR]` (quartiles by linear interpolation at
    `(n - 1) × p`).
  - **One-off expenses**: the average of what is above that range, of one week at most 4 × usual spending. When usual
    spending is 0 (most weeks are quiet) the limit is the upper edge of the usual range of the weeks with an expense, with
    at least 4. What is above even that is shown as left out: one car must not weigh on a whole year.
  - **Irregular income**: the average of `I`, of one week at most the upper edge of the usual range of the weeks with an
    income when there are at least 4 of them, else 4 × usual spending.
  - `m` = usual spending + one-off expenses - irregular income; `s` = the sample standard deviation of the weeks made of
    the same three parts; `n` = the number of weeks.
- **Events** from `asOf + 1` to the horizon: every date of the regular payments with a non-zero effect on the scope, and
  the payments entered ahead (entries after `asOf`). What is over but unpaid becomes an event on `asOf + 1`, marked as
  late: ONE for a subscription's unsettled dates from `asOf - 10` to `asOf` after its last payment (none without any
  payment in the history: it may be paid and only not linked), and a found series' next date when it is not after `asOf`.
  ◆ In the days nobody has entered yet (1.1) EVERY such date is an event, also older ones, and so is each date of a
  recurrence without its transaction. A payment without a known own account counts only in "Everyday accounts"; a single
  account says how many were left out.
- ◆ **Unknown days**: for every account of the scope that is behind, its own `m` (of its own weeks) × days ÷ 7 is one more
  event on `asOf + 1`, "usual spending of the days not entered yet", and its variance (below) adds to the range. The
  screen names these accounts and their last days. When a transfer from or to the account in these days is known from the
  other side, `m` is without transfers: what is put aside has nothing missing. Nothing for an account when the others have had
  more purchases a week in these days than before, by at least half of its own number: the shopping goes from another card
  now. Purchases are counted, not added up, because a television is only one of them, and the weeks before the others were used
  at all do not count, unless fewer than 8 are left. And no more than the money of the account with the late incomes it should
  have got, unless it is a credit card: a wallet nobody keeps up loses only what is in it.
- ◆ **An archived account**: a found transfer from or to it does not come any more. A recurrence goes on until the user stops it,
  and the look back is about days before that.
- ◆ **Payments entered ahead** stand for the regular ones: each transaction for one due date of a payment at most, of all together
  by the smallest distance (2.3). To count a rent twice is worse than to miss a bonus.
  - **Whose it is.** The same type and party (cash: also the same description, or the name of the subscription in it), or linked to
    a subscription of that payment. What is linked to a subscription stands for no other one, and it settles its date by the rule
    of 2.3 whatever it costs. Each split may be a payment by itself; when none is, all splits to that party together (of a
    recurrence all splits, because it costs what all its payees get).
  - **The price** is at most 1.35 times more or less, or from half to twice when it is called the same: like the description of the
    last payment, the subscription or the recurrence, apart from the numbers and the month ("Mzda prosinec", "Mzda leden"), or an
    income called a wage. An income may be more without a limit, because the bonus may be in it. The price does not matter for a
    transfer, a linked payment and the transaction the app has made for that very date.
  - **The day** is at most 5 days off. Further (up to half a period, the difference of the price and the days ÷ 31 together at most
    0.55) only what is linked, called the same, or a withdrawal for the same price (2 %) with a month in its name. When it names a
    month, that of the date may be paid up to a whole period sooner, and one of the next six months is another one. A late date
    counts as tomorrow. Dates up to 15 days behind the horizon take part (the web: 5), so that a payment due later does not take
    the place of one due before the end.
  - **What comes beside it** for whatever price: a 13th salary, a bonus, a settlement, arrears, a deposit. Only when it is called
    nothing else: besides words like "yearly", what a settlement is for, months and numbers no other word, because "Nájem a
    doplatek", "Odměna z dohody" or the name of the payer may well be the payment itself; and not when the regular one is called so
    too. A plain reward only beside what is called a wage. With a month and more money it is the wage with a bonus. A deposit and a
    settlement for a year come beside any bill; another settlement, arrears, the rest or an advance for services, for another price
    and without a month, only beside a rent, and all but an advance beside an advance: elsewhere the bill itself is called so. The
    words are in `EnteredAhead.kt` (web: `outlookLogic.ts`).
- **Balance** of day `d` (1..horizon): `start + events up to d - m × w`, `w = d / 7`, rounded to the currency's decimals.
  **Range**: ± `1.28 × sqrt(s² × (w + w² / n) + v)`, in floating point and rounded likewise; `w² / n` is how little is
  known about the average itself, `v` the sum of the squared deviations (2.1, ◆ in the currency of the scope) of the
  events up to that day. Meant for 8 of 10 cases; see 4.1 for what was measured.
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
  13 whole weeks before that day, ◆ and only when the balance 30 days later is known (1.1). Subscriptions and recurrences are
  today's.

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

Weak spots: invoices and freelance work (error about 1 after 90 days), payments seen only once (a yearly insurance in the
first year), and a salary that moves around the last day. The payment monitor found all regular payments of these
households and one wrong in about 30 of them (before: more than one in each). Real data differ; measure again after every
change of the rules. `app/src/test/resources/outlook/households.txt` holds 12 households with the web's results, which the
Android app has to repeat to the cent.

### 4.2 ◆ How good it is when data are not ideal

Three larger simulations (Android, December 2026): 78 kinds of households, 80 or 100 of each, whose whole future is
generated, so the truth uses no rule of the app. Before = 0.20.0. "Regular money" is what the monitor and the emergency
fund count, the mean error of a household; the outlook is the mean error in months of spending after 30 and 90 days. The
last column is the same kind of household without the problem.

| | before | now | without the problem |
|---|---|---|---|
| statement a month old: regular money out / in | 27 / 34 % | 3 / 2 % | 2 / 1 % |
| – outlook | 0.56, 1.20 | 0.33, 0.57 | 0.30, 0.46 |
| statement a quarter old: regular money | 71 / 85 % | 5 / 2 % | 2 / 1 % |
| – outlook | 0.79, 1.65 | 0.48, 0.80 | 0.30, 0.46 |
| one of two accounts 10 to 75 days old: outlook | 0.58, 1.00 | 0.49, 0.80 | 0.23, 0.47 |
| the server makes the recurrences, the rest is weeks old: outlook | 0.98, 1.47 | 0.37, 0.51 | 0.20, 0.42 |
| – wrong "did not come" in 100 households | 90 | 1 | 2 |
| kept as a subscription and a recurrence without a link: regular money | 28 % | 1 % | 0 % |
| a recurrence in a shop, for cash: usual spending lost | 22, 30 % | 0, 0 % | 0 % |
| all 29 kinds of overlaps together: regular money | 7.6 % | 2.8 % | 0 % |
| – outlook | 0.17, 0.35 | 0.14, 0.25 | 0.15, 0.25 |
| rent and services in one transaction, linked: that payment | 71 % | 0 % | |
| – outlook | 0.21, 0.55 | 0.13, 0.24 | 0.16, 0.28 |
| a bonus entered ahead beside the salary: outlook after 30 days | 0.51 | 0.18 | 0.16 |
| wage on an account in euros, exchanged every month: outlook | 0.38, 1.06 | 0.17, 0.33 | 0.16, 0.28 |

14 500 random households with payments in parts and links lost at random, none of them used while the rule was made: the
price of the subscription is more than 2 % off in 17 % (before 65 %), the monthly sum in 23 % (58 %). Another 12 000
without a lost link, with prices that vary and other services on the bill: worse in 22, better in 24. 12 000 random payees
with one to three contracts each, kept in any way: the yearly sum is off by 7.8 % (before 25.5 %). Another 800 households
with nothing special give exactly the same as before. `RegularMoneyAccuracyTest` guards a small version of it.

Known weak spots:

- a hole in the middle of the data: the payments in it look like missed ones, and older payments than the hole may be lost;
- an account more than 45 days behind while another one goes on, which looks like one that is no longer used;
- a really quiet time longer than a week (and 4 times the usual spacing) looks like missing data until something is entered;
- a rent of a flat the user has left, while its subscription is still on, counts beside the new one for up to 3.5 months;
- a subscription switched off while its payments go on is known to go on only from the next payment after the switch;
- two contracts for one price on one day at one company that nobody keeps count as usual spending; a kept one whose price
  is more than twice what is paid counts beside it;
- a payment entered ahead only in part, a company whose name has fewer than 4 letters or has changed, and a bonus or a settlement
  entered ahead with any other word in its name, which stands for the salary or the rent;
- a payment in parts that loses all its links in the very month one of its parts ends, or one of them more than doubles
  and the parts go to several payees: the rest is not recognized, as before.

## 5. Year in review

- Years from the running one back; opens on the running one, in January and February on the last one. The range ends today
  in the running year. The comparison is the same range a year earlier (29 February becomes the 28th), but only its months
  from the first one with money: those before it are from before the user started. When that one is not January and has no
  expense in its first 7 days, they started in the middle of it and it is left out too. The text names the months.
- From the server: `incomeExpenseHistory(MONTH)`, `expensesByCategory` and `expensesByCounterparty` of the range,
  the first two also of the year before; net worth from `summary` of the last day before the year and of the last day of
  the range. Only one currency: the primary one, or with nothing in it the one most was spent in (`tableCurrency`, as in
  the monthly comparison); others are named in a note.
- From the history (1) when it covers the range, else its own load: transactions (groups) in the range, the most
  expensive payment (withdrawal group), the most expensive day (both in the primary currency, a tie: the earlier), the
  most visited merchant (withdrawal groups, at least 3, not the cash account; a tie: the larger sum), the weekday with the
  most withdrawal groups (a tie: the earlier in the week), days without spending and the longest run of them (from the
  first entry of the range on), expenses per day (over the same days), payments of subscriptions. Incomplete history:
  these are left out with a note.
- Months with data count from the first one with money. The dearest and the cheapest month are shown from 3 whole months.
- Movers: the category with the largest increase and the one with the largest decrease against the year before, only
  when the year before has data from its first month on. Expenses without a category are no category, here and on the picture.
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
   2027-01-14 → ended (◆ when these days are known, 1.1).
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
17. A real case: an opening balance on 2025-12-31, everyday spending for the last 9 weeks, invoices of 128000 on
    2026-11-05 and 146000 on 2026-12-11 and three small refunds → 8 weeks, a regular income of 128000; the first version
    had 51 weeks, no usual spending and no regular income.

◆ In the Android tests `RegularPaymentsTest`, `OutlookLogicTest`, `PaymentSeriesTest`, `KnownUntilTest`, `EnteredAheadTest`,
`YearlyCostTest` and `ReserveLogicTest`:

18. Payments of 300 on the 5th of Aug–Nov, `asOf` 2027-01-03, shopping on every other day until 2026-12-16 → the series
    goes on, until 2026-12-17 → ended; shopping only from another account until 2026-12-21 → goes on, until today → ended.
19. Rent 12000 on the 5th, linked to a subscription "Bydlení" from the 5th, the 1st or the 15th, and a recurrence 12000 on
    the 5th for the same landlord without a link → one payment. Two contracts of 1000 on the 5th at one insurer, one of
    them linked, both paid every month → two. A recurrence of 12500 from 2027-03-05 → January and February come as before.
20. Rent 12000 and services 3000 as splits, both linked → 15000. Calls 300 and internet 149 as splits, both linked, since
    October the calls without a link → 449, no price change; for 350 → 499; with a recurrence of 300 for them → 149 and
    300. Operator 500 on the 12th, in December with a second split of 5000 → 500, no price change. Contracts 943 and 1200
    paid as two splits and kept as two recurrences → two payments, kept as nothing → one of 2143.
21. A salary of 42000 on the 10th and 5000 or 25000 "Bonus" entered ahead for 2027-01-12 → both come; 45000 "January" or
    90000 → only the one entered.
22. A subscription "Netflix" 199 from the 1st without any payment, and NETFLIX.COM 259 on the 12th from another account →
    one payment of 259 on the 12th from that account.
23. A salary of 40000 kept as a recurrence, with 65000 or 85000 in December → 40000, once. A recurrence of 8000, paid
    8000, 8000, 9500, 9500, 9500 → 9500. Energies 1500 linked until August and 3400 without a link since September → 3400.
24. 1500 on the 5th and the 20th of every month to one payee → two monthly payments, however they are kept; 350 every two
    weeks → one. A salary of 40000 with 80000 in December → 40000, with 42000 → 42000.
25. 300 spent every third day until 2026-11-30, a salary of 42000 on the 10th and a rent of 12000 on the 5th, `asOf`
    2026-12-22 → December's rent and salary and about 2200 of spending come tomorrow.
26. A salary "Mzda" of 42000 on the 10th and "13. plat" for 42000 or "Prémie" for 35000 entered ahead for 2027-01-12 → both come;
    "Mzda leden" for 30000 → only that one. A rent "Nájem" of 12000 on the 5th and "Vyúčtování" for 10000 on 2027-01-07 → both;
    "Nájem + záloha na služby leden" for 12500 → only that one; "Nájem únor" for 12000 on 2027-01-20 → the rent of January too.
27. A salary, a rent and other bills on an account entered until 2026-11-25, and a card entered every day → behind from 2026-12-12,
    2 days after the salary that did not come. Only Netflix has moved to the card since → still behind.
28. An instalment of 14850 to a mortgage and interest of 8990 charged to it every month → 178200 a year. Netflix 239 from a debt
    repaid by irregular sums → 2868, by 2000 every month → 24000.
