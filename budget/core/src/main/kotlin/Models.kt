package com.budgethq.core

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.LocalDate
import java.util.UUID

/*
 * One authoritative record per financial event. See docs/ARCHITECTURE.md and docs/FINANCIAL_ENGINE.md.
 * All money is Long minor units (cents). Amounts are positive; direction comes from the type.
 */
fun newId(): String = UUID.randomUUID().toString()

enum class SpaceKind(val label: String) { PERSONAL("Personal"), HOUSEHOLD("Household"), BUSINESS("Business"), PROJECT("Project") }

enum class AccountType(val label: String, val liability: Boolean = false, val liquid: Boolean = true) {
    EVERYDAY("Everyday bank account"), SAVINGS("Savings account", liquid = false), CASH("Cash"),
    WALLET("Digital wallet"), BUSINESS("Business account"), OTHER("Other account", liquid = false),
    CREDIT_CARD("Credit card", true, false), LOAN("Personal loan", true, false),
    MORTGAGE("Mortgage", true, false), BNPL("Buy now, pay later", true, false),
    VEHICLE_LOAN("Vehicle loan", true, false), FAMILY_LOAN("Loan from family or a friend", true, false),
    INTEREST_FREE("Interest-free finance", true, false), OTHER_DEBT("Other debt", true, false),
}

enum class TxnType(val label: String) {
    INCOME("Income"), EXPENSE("Expense"), REFUND("Refund"), TRANSFER("Transfer"),
    SETTLEMENT("Household contribution"), ADJUSTMENT_UP("Balance adjustment (+)"), ADJUSTMENT_DOWN("Balance adjustment (−)"),
}

enum class Cycle(val label: String) {
    DAY("days"), WEEK("weeks"), MONTH("months"), YEAR("years"),
    MONTH_END("last day of month"), FIRST_BUSINESS_DAY("first business day"), LAST_BUSINESS_DAY("last business day"),
}

enum class WeekendRule(val label: String) { NONE("Leave on the weekend"), BEFORE("Move to Friday"), AFTER("Move to Monday") }

enum class Certainty(val label: String) { CONFIRMED("Confirmed"), EXPECTED("Expected"), ESTIMATED("Estimated"), UNCERTAIN("Uncertain") }

enum class SplitMode(val label: String) {
    PERSONAL("Personal, not shared"), EQUAL("Equal shares"), PERCENT("Percentages or ratio"),
    FIXED("Fixed amounts"), INCOME("In proportion to income"),
}

enum class ForecastMethod(val label: String) {
    AUTO("Choose automatically"), FIXED("Fixed amount"), LAST("Last amount"), MEAN("Average of all bills"),
    MEDIAN("Median of all bills"), ROLLING("Average of the last 3"), SEASONAL("Same time last year"),
}

enum class BucketKind(val label: String) {
    BILLS("Covers upcoming bills"), SPENDING("Everyday spending"), RESERVED("Reserved or savings"),
}

/** How one rule turns a pay into an amount for a bucket. Rules run in order; later ones only get what is left. */
enum class AllocMode(val label: String) {
    PERCENT("Percentage of the pay"), FIXED("Fixed amount"), BILLS_DUE("Enough for bills before the next pay"),
    TARGET("What its target needs per pay"), FILL("Top up to a balance"), REST("Whatever is left"),
}

@Entity
data class Space(@PrimaryKey val id: String = newId(), val name: String, val kind: SpaceKind, val archived: Boolean = false)

@Entity
data class Participant(
    @PrimaryKey val id: String = newId(), val name: String, val isSelf: Boolean = false,
    /** Entered explicitly by the user; only ever printed on a report when they tick it. */
    val paymentDetails: String = "", val archived: Boolean = false,
)

@Entity(primaryKeys = ["spaceId", "participantId"], foreignKeys = [
    ForeignKey(entity = Space::class, parentColumns = ["id"], childColumns = ["spaceId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(entity = Participant::class, parentColumns = ["id"], childColumns = ["participantId"], onDelete = ForeignKey.RESTRICT),
], indices = [Index("participantId")])
data class SpaceMember(val spaceId: String, val participantId: String)

@Entity(foreignKeys = [ForeignKey(entity = Space::class, parentColumns = ["id"], childColumns = ["spaceId"], onDelete = ForeignKey.RESTRICT)], indices = [Index("spaceId")])
data class Account(
    @PrimaryKey val id: String = newId(), val spaceId: String, val name: String, val type: AccountType,
    /** Signed. For a liability, money owed is negative. */
    val openingMinor: Long = 0, val openingDate: LocalDate,
    val inSafeToSpend: Boolean = true, val archived: Boolean = false, val currency: String = "AUD",
)

@Entity
data class Category(@PrimaryKey val id: String = newId(), val name: String, val essential: Boolean = false, val income: Boolean = false, val archived: Boolean = false)

@Entity(foreignKeys = [
    ForeignKey(entity = Space::class, parentColumns = ["id"], childColumns = ["spaceId"], onDelete = ForeignKey.RESTRICT),
    ForeignKey(entity = Participant::class, parentColumns = ["id"], childColumns = ["participantId"], onDelete = ForeignKey.RESTRICT),
], indices = [Index("spaceId"), Index("participantId")])
data class IncomeSource(
    @PrimaryKey val id: String = newId(), val spaceId: String, val participantId: String, val name: String,
    /** Net amount per pay. */
    val amountMinor: Long, val unit: Cycle, val every: Int, val anchor: LocalDate, val nextDate: LocalDate,
    val certainty: Certainty = Certainty.EXPECTED, val accountId: String? = null, val oneOff: Boolean = false, val active: Boolean = true,
)

/** A persistent expense: a bill, subscription or purchasing pattern. Its history lives in [Bill] and [Txn]. */
@Entity(foreignKeys = [ForeignKey(entity = Space::class, parentColumns = ["id"], childColumns = ["spaceId"], onDelete = ForeignKey.RESTRICT)], indices = [Index("spaceId")])
data class Expense(
    @PrimaryKey val id: String = newId(), val spaceId: String, val name: String, val provider: String = "",
    val categoryId: String? = null, val essential: Boolean = true,
    /** Null schedule means the next date is estimated from billing history. */
    val unit: Cycle? = null, val every: Int = 1, val anchor: LocalDate? = null, val nextDue: LocalDate? = null,
    val weekend: WeekendRule = WeekendRule.NONE,
    val method: ForecastMethod = ForecastMethod.AUTO, val manualMinor: Long? = null,
    /** Who normally pays the provider. */
    val payerId: String, val accountId: String? = null, val autoPay: Boolean = false,
    val usageUnit: String = "", val notes: String = "", val active: Boolean = true,
)

/** Dated allocation rule. Changing how an expense is split adds a row; it never rewrites past shares. */
@Entity(foreignKeys = [ForeignKey(entity = Expense::class, parentColumns = ["id"], childColumns = ["expenseId"], onDelete = ForeignKey.CASCADE)], indices = [Index("expenseId")])
data class SplitRule(
    @PrimaryKey val id: String = newId(), val expenseId: String, val effectiveFrom: LocalDate, val mode: SplitMode,
    /** participantId to weight; meaning depends on [mode]. */
    val weights: Map<String, Long>, val createdAt: Long = System.currentTimeMillis(),
)

/** One actual bill from a provider. Paid status is derived from linked transactions, never stored. */
@Entity(foreignKeys = [ForeignKey(entity = Expense::class, parentColumns = ["id"], childColumns = ["expenseId"], onDelete = ForeignKey.CASCADE)], indices = [Index("expenseId"), Index("dueDate")])
data class Bill(
    @PrimaryKey val id: String = newId(), val expenseId: String, val billDate: LocalDate, val dueDate: LocalDate,
    val amountMinor: Long, val periodStart: LocalDate? = null, val periodEnd: LocalDate? = null,
    val usageMilli: Long? = null, val fixedChargeMinor: Long? = null, val notes: String = "",
    /** Obligation snapshot, participantId to cents; sums to amountMinor. */
    val shares: Map<String, Long> = emptyMap(),
    /** The prediction this bill replaced, kept for accuracy checks. */
    val predictedDate: LocalDate? = null, val predictedMinor: Long? = null, val predictedMethod: String? = null,
)

@Entity(foreignKeys = [
    ForeignKey(entity = Space::class, parentColumns = ["id"], childColumns = ["spaceId"], onDelete = ForeignKey.RESTRICT),
    ForeignKey(entity = Account::class, parentColumns = ["id"], childColumns = ["accountId"], onDelete = ForeignKey.RESTRICT),
    ForeignKey(entity = Account::class, parentColumns = ["id"], childColumns = ["toAccountId"], onDelete = ForeignKey.RESTRICT),
    ForeignKey(entity = Bill::class, parentColumns = ["id"], childColumns = ["billId"], onDelete = ForeignKey.RESTRICT),
    ForeignKey(entity = Expense::class, parentColumns = ["id"], childColumns = ["expenseId"], onDelete = ForeignKey.RESTRICT),
], indices = [Index("spaceId"), Index("accountId"), Index("toAccountId"), Index("billId"), Index("expenseId"), Index("date"), Index("bucketId")])
data class Txn(
    @PrimaryKey val id: String = newId(), val type: TxnType, val date: LocalDate, val amountMinor: Long, val spaceId: String,
    /** Null when the money did not move through an account tracked here (someone else paid, or old history). */
    val accountId: String? = null, val toAccountId: String? = null,
    val categoryId: String? = null, val merchant: String = "", val notes: String = "",
    val paidById: String? = null, val toParticipantId: String? = null,
    val expenseId: String? = null, val billId: String? = null, val incomeSourceId: String? = null, val bucketId: String? = null,
    /** Who the cost belongs to, participantId to cents. Empty means wholly personal to the payer. */
    val shares: Map<String, Long> = emptyMap(),
    val createdAt: Long = System.currentTimeMillis(), /** The bill a settlement was recorded with, so both are removed together. */
    val linkId: String = "",
)

@Entity(foreignKeys = [ForeignKey(entity = Account::class, parentColumns = ["id"], childColumns = ["accountId"], onDelete = ForeignKey.RESTRICT)], indices = [Index("accountId")])
data class Bucket(
    @PrimaryKey val id: String = newId(), val accountId: String, val name: String, val kind: BucketKind,
    val targetMinor: Long? = null, val targetDate: LocalDate? = null, /** Share of income in basis points. */ val percentBp: Int = 0,
    val sort: Int = 0, val archived: Boolean = false,
    /** Set for a sinking fund: the bill it saves for. Its target then follows that bill's next prediction. */
    val expenseId: String? = null,
    @ColumnInfo(defaultValue = "0") val priority: Int = 0, @ColumnInfo(defaultValue = "") val notes: String = "",
)

/** Virtual movement into (+) or out of (−) a bucket. Never changes a bank balance. */
@Entity(foreignKeys = [ForeignKey(entity = Bucket::class, parentColumns = ["id"], childColumns = ["bucketId"], onDelete = ForeignKey.CASCADE)], indices = [Index("bucketId")])
data class BucketMove(@PrimaryKey val id: String = newId(), val bucketId: String, val date: LocalDate, val amountMinor: Long, val note: String = "", val createdAt: Long = System.currentTimeMillis())

@Entity(foreignKeys = [
    ForeignKey(entity = Space::class, parentColumns = ["id"], childColumns = ["spaceId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(entity = Category::class, parentColumns = ["id"], childColumns = ["categoryId"], onDelete = ForeignKey.CASCADE),
], indices = [Index("spaceId"), Index("categoryId")])
data class BudgetLine(@PrimaryKey val id: String = newId(), val spaceId: String, val categoryId: String, val amountMinor: Long, val unit: Cycle, val every: Int, val anchor: LocalDate,
    /** When set, unspent (or overspent) money carries forward from the period containing this date. */
    val rolloverFrom: LocalDate? = null)

/** Allocation rule for one income source. An income with no rules uses the plain bucket percentages. */
@Entity(foreignKeys = [
    ForeignKey(entity = IncomeSource::class, parentColumns = ["id"], childColumns = ["incomeId"], onDelete = ForeignKey.CASCADE),
    ForeignKey(entity = Bucket::class, parentColumns = ["id"], childColumns = ["bucketId"], onDelete = ForeignKey.CASCADE),
], indices = [Index("incomeId"), Index("bucketId")])
data class AllocRule(
    @PrimaryKey val id: String = newId(), val incomeId: String, val bucketId: String, val mode: AllocMode,
    /** Basis points for PERCENT, cents for FIXED and FILL, otherwise unused. */
    val value: Long = 0, val minMinor: Long? = null, val maxMinor: Long? = null,
    /** Condition: only applies when the pay is at least this much. */
    val ifAtLeast: Long? = null, val sort: Int = 0,
)

/** Loan terms for a liability account. What is owed is always the account's balance, never a second copy. */
@Entity(foreignKeys = [ForeignKey(entity = Account::class, parentColumns = ["id"], childColumns = ["accountId"], onDelete = ForeignKey.CASCADE)])
data class Debt(
    @PrimaryKey val accountId: String, /** Thousandths of a percent a year: 6.125% is 6125. */ val rateMilli: Int,
    val repaymentMinor: Long, val unit: Cycle, val every: Int, val anchor: LocalDate, val nextDue: LocalDate,
    val extraMinor: Long = 0, /** Charged by the lender with each repayment. */ val feeMinor: Long = 0,
    val originalMinor: Long? = null, val promoRateMilli: Int? = null, val promoUntil: LocalDate? = null,
    val payFromId: String? = null, /** Off when the repayment is already tracked as a regular bill. */ val inForecast: Boolean = true,
    /** Order for a custom payoff plan, lowest first. */ val priority: Int = 0, val notes: String = "",
)

@Entity
data class Reminder(@PrimaryKey val id: String = newId(), val title: String, val date: LocalDate, val unit: Cycle? = null, val every: Int = 1, val notes: String = "", val done: Boolean = false)

/** A named set of calculator inputs. Results are always recalculated, never stored. */
@Entity
data class SavedCalc(@PrimaryKey val id: String = newId(), val calcId: String, val name: String, val inputs: String, val createdAt: Long = System.currentTimeMillis())

@Entity
data class Audit(@PrimaryKey val id: String = newId(), val at: Long = System.currentTimeMillis(), val action: String, val entity: String, val entityId: String, val before: String = "")

/** Immutable copy of a generated document. */
@Entity
data class ReportSnapshot(
    @PrimaryKey val id: String = newId(), val reference: String, val title: String, val createdAt: Long,
    val fromDate: LocalDate, val toDate: LocalDate, val forecastTo: LocalDate?, val spaceId: String, val recipientId: String?,
    val plainText: String, val csv: String, @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val pdf: ByteArray,
)

/** Everything the calculations need, read from the database in one consistent pass. */
data class Books(
    val spaces: List<Space> = emptyList(), val participants: List<Participant> = emptyList(), val members: List<SpaceMember> = emptyList(),
    val accounts: List<Account> = emptyList(), val categories: List<Category> = emptyList(), val incomes: List<IncomeSource> = emptyList(),
    val expenses: List<Expense> = emptyList(), val rules: List<SplitRule> = emptyList(), val bills: List<Bill> = emptyList(),
    val txns: List<Txn> = emptyList(), val buckets: List<Bucket> = emptyList(), val moves: List<BucketMove> = emptyList(),
    val budgets: List<BudgetLine> = emptyList(), val allocRules: List<AllocRule> = emptyList(), val debts: List<Debt> = emptyList(),
    val reminders: List<Reminder> = emptyList(), val savedCalcs: List<SavedCalc> = emptyList(),
) {
    val self: Participant? by lazy { participants.firstOrNull { it.isSelf } }
    val billsByExpense by lazy { bills.sortedBy { it.billDate }.groupBy { it.expenseId } }
    val paymentsByBill by lazy { txns.filter { it.billId != null }.groupBy { it.billId!! } }
    private val people by lazy { participants.associateBy { it.id } }
    private val cats by lazy { categories.associateBy { it.id } }
    fun person(id: String?) = people[id]?.name ?: "Unknown"
    fun category(id: String?) = cats[id]?.name ?: "Uncategorised"
    fun membersOf(spaceId: String) = members.filter { it.spaceId == spaceId }.mapNotNull { people[it.participantId] }.sortedWith(compareBy({ !it.isSelf }, { it.name }))
}
