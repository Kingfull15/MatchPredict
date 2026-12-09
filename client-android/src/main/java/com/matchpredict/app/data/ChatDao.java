package com.matchpredict.app.data;

import androidx.lifecycle.LiveData;
import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

@Dao
public interface ChatDao {
    /** A message that arrives twice is stored once. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    void add(StoredMessage message);

    @Query("SELECT * FROM messages WHERE owner = :owner AND chat = :chat ORDER BY sentAtMillis, id")
    LiveData<List<StoredMessage>> messages(int owner, String chat);

    @Query("SELECT chat, peerName, text, MAX(sentAtMillis) AS sentAtMillis FROM messages "
            + "WHERE owner = :owner AND chat LIKE :prefix || '%' GROUP BY chat ORDER BY sentAtMillis DESC")
    LiveData<List<PrivateChat>> privateChats(int owner, String prefix);
}
