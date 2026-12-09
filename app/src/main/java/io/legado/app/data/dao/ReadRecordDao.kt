package io.legado.app.data.dao

import androidx.room.*
import io.legado.app.data.entities.ReadRecord
import io.legado.app.data.entities.ReadRecordShow

@Dao
interface ReadRecordDao {

    @get:Query("select * from readRecord")
    val all: List<ReadRecord>

    @get:Query(
        """
        select r.bookName, r.readTime, r.lastRead, b.coverUrl, b.author, b.origin
        from (
            select bookName, sum(readTime) as readTime, max(lastRead) as lastRead
            from readRecord
            group by bookName
        ) r
        left join (
            select name,
                max(case when customCoverUrl is null or customCoverUrl = '' then coverUrl else customCoverUrl end) as coverUrl,
                max(author) as author,
                max(origin) as origin
            from books
            group by name
        ) b on b.name = r.bookName
        order by r.bookName collate localized"""
    )
    val allShow: List<ReadRecordShow>

    @get:Query("select sum(readTime) from readRecord")
    val allTime: Long

    @Query(
        """
        select r.bookName, r.readTime, r.lastRead, b.coverUrl, b.author, b.origin
        from (
            select bookName, sum(readTime) as readTime, max(lastRead) as lastRead
            from readRecord
            where bookName like '%' || :searchKey || '%'
            group by bookName
        ) r
        left join (
            select name,
                max(case when customCoverUrl is null or customCoverUrl = '' then coverUrl else customCoverUrl end) as coverUrl,
                max(author) as author,
                max(origin) as origin
            from books
            group by name
        ) b on b.name = r.bookName
        order by r.bookName collate localized"""
    )
    fun search(searchKey: String): List<ReadRecordShow>

    @Query("select sum(readTime) from readRecord where bookName = :bookName")
    fun getReadTime(bookName: String): Long?

    @Query("select readTime from readRecord where deviceId = :androidId and bookName = :bookName")
    fun getReadTime(androidId: String, bookName: String): Long?

    @Query("""
        insert into readRecord (deviceId, bookName, readTime, lastRead)
        values (:deviceId, :name, :time, :lastRead)
        on conflict(deviceId, bookName) do update set
        readTime = readTime + :time, lastRead = max(lastRead, :lastRead)
    """)
    fun addTime(deviceId: String, name: String, time: Long, lastRead: Long)

    @Query("update readRecord set readTime = max(0, readTime - :time) where deviceId = :deviceId and bookName = :name")
    fun subtractTime(deviceId: String, name: String, time: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(vararg readRecord: ReadRecord)

    @Update
    fun update(vararg record: ReadRecord)

    @Delete
    fun delete(vararg record: ReadRecord)

    @Query("delete from readRecord")
    fun clear()

    @Query("delete from readRecord where bookName = :bookName")
    fun deleteByName(bookName: String)
}
