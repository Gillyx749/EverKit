package com.budgethq.app

import android.content.Context
import androidx.room.*
import com.budgethq.core.*
import org.json.JSONObject
import java.time.LocalDate

class Converters {
    @TypeConverter fun date(v: LocalDate?): Long? = v?.toEpochDay()
    @TypeConverter fun toDate(v: Long?): LocalDate? = v?.let(LocalDate::ofEpochDay)
    @TypeConverter fun map(v: Map<String, Long>): String = JSONObject(v.toSortedMap() as Map<*, *>).toString()
    @TypeConverter fun toMap(v: String): Map<String, Long> { val o = JSONObject(v); return o.keys().asSequence().associateWith { o.getLong(it) } }
}

data class SnapshotInfo(val id: String, val reference: String, val title: String, val createdAt: Long, val fromDate: LocalDate, val toDate: LocalDate, val recipientId: String?)

@Dao
interface BooksDao {
    @Upsert suspend fun space(v: Space)
    @Upsert suspend fun participant(v: Participant)
    @Upsert suspend fun member(v: SpaceMember)
    @Upsert suspend fun account(v: Account)
    @Upsert suspend fun category(v: Category)
    @Upsert suspend fun income(v: IncomeSource)
    @Upsert suspend fun expense(v: Expense)
    @Upsert suspend fun rule(v: SplitRule)
    @Upsert suspend fun bill(v: Bill)
    @Upsert suspend fun txn(v: Txn)
    @Upsert suspend fun bucket(v: Bucket)
    @Upsert suspend fun move(v: BucketMove)
    @Upsert suspend fun budget(v: BudgetLine)
    @Upsert suspend fun allocRule(v: AllocRule)
    @Upsert suspend fun debt(v: Debt)
    @Upsert suspend fun reminder(v: Reminder)
    @Upsert suspend fun savedCalc(v: SavedCalc)
    @Insert suspend fun audit(v: Audit)
    @Insert suspend fun snapshot(v: ReportSnapshot)

    @Query("SELECT * FROM Space ORDER BY archived, name") suspend fun spaces(): List<Space>
    @Query("SELECT * FROM Participant ORDER BY isSelf DESC, name") suspend fun participants(): List<Participant>
    @Query("SELECT * FROM SpaceMember") suspend fun members(): List<SpaceMember>
    @Query("SELECT * FROM Account ORDER BY archived, name") suspend fun accounts(): List<Account>
    @Query("SELECT * FROM Category ORDER BY name") suspend fun categories(): List<Category>
    @Query("SELECT * FROM IncomeSource ORDER BY nextDate") suspend fun incomes(): List<IncomeSource>
    @Query("SELECT * FROM Expense ORDER BY name") suspend fun expenses(): List<Expense>
    @Query("SELECT * FROM SplitRule") suspend fun rules(): List<SplitRule>
    @Query("SELECT * FROM Bill ORDER BY billDate") suspend fun bills(): List<Bill>
    @Query("SELECT * FROM Txn ORDER BY date DESC, createdAt DESC") suspend fun txns(): List<Txn>
    @Query("SELECT * FROM Bucket ORDER BY sort, name") suspend fun buckets(): List<Bucket>
    @Query("SELECT * FROM BucketMove ORDER BY createdAt") suspend fun moves(): List<BucketMove>
    @Query("SELECT * FROM BudgetLine") suspend fun budgets(): List<BudgetLine>
    @Query("SELECT * FROM AllocRule ORDER BY sort") suspend fun allocRules(): List<AllocRule>
    @Query("SELECT * FROM Debt") suspend fun debts(): List<Debt>
    @Query("SELECT * FROM Reminder ORDER BY done, date") suspend fun reminders(): List<Reminder>
    @Query("SELECT * FROM SavedCalc ORDER BY createdAt DESC") suspend fun savedCalcs(): List<SavedCalc>
    @Query("DELETE FROM AllocRule WHERE incomeId = :id") suspend fun clearRules(id: String)
    @Query("DELETE FROM Debt WHERE accountId = :id") suspend fun deleteDebt(id: String)
    @Query("DELETE FROM Reminder WHERE id = :id") suspend fun deleteReminder(id: String)
    @Query("DELETE FROM SavedCalc WHERE id = :id") suspend fun deleteCalc(id: String)

    @Query("SELECT * FROM Txn WHERE id = :id") suspend fun txnById(id: String): Txn?
    @Query("SELECT * FROM Txn WHERE billId = :id ORDER BY date, createdAt") suspend fun payments(id: String): List<Txn>
    @Query("SELECT * FROM Txn WHERE linkId = :id") suspend fun linked(id: String): List<Txn>
    @Query("DELETE FROM Txn WHERE id = :id") suspend fun deleteTxn(id: String)
    @Query("DELETE FROM Bill WHERE id = :id") suspend fun deleteBill(id: String)
    @Query("DELETE FROM Expense WHERE id = :id") suspend fun deleteExpense(id: String)
    @Query("DELETE FROM BudgetLine WHERE id = :id") suspend fun deleteBudget(id: String)
    @Query("DELETE FROM IncomeSource WHERE id = :id") suspend fun deleteIncome(id: String)

    @Query("SELECT id, reference, title, createdAt, fromDate, toDate, recipientId FROM ReportSnapshot ORDER BY createdAt DESC") suspend fun snapshots(): List<SnapshotInfo>
    @Query("SELECT * FROM ReportSnapshot WHERE id = :id") suspend fun snapshotById(id: String): ReportSnapshot?
    @Query("DELETE FROM ReportSnapshot WHERE id = :id") suspend fun deleteSnapshot(id: String)
    @Query("SELECT * FROM Audit ORDER BY at DESC LIMIT 300") suspend fun audits(): List<Audit>
}

val BOOK_TABLES = arrayOf("Space", "Participant", "SpaceMember", "Account", "Category", "IncomeSource", "Expense", "SplitRule", "Bill", "Txn", "Bucket", "BucketMove", "BudgetLine", "AllocRule", "Debt", "Reminder", "SavedCalc")
/** Parents before children, so rows can be restored in this order. */
val ALL_TABLES = BOOK_TABLES.toList() + listOf("Audit", "ReportSnapshot")
const val SCHEMA = 2

@Database(entities = [Space::class, Participant::class, SpaceMember::class, Account::class, Category::class, IncomeSource::class, Expense::class,
    SplitRule::class, Bill::class, Txn::class, Bucket::class, BucketMove::class, BudgetLine::class, AllocRule::class, Debt::class, Reminder::class, SavedCalc::class, Audit::class, ReportSnapshot::class], version = SCHEMA, exportSchema = false)
@TypeConverters(Converters::class)
abstract class BudgetDb : RoomDatabase() {
    abstract fun dao(): BooksDao

    companion object {
        /** In memory only: the vault's files are the records. See [BudgetSession]. */
        fun open(context: Context): BudgetDb = Room.inMemoryDatabaseBuilder(context, BudgetDb::class.java).build()
    }
}
