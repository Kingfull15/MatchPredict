package com.matchpredict.app.data;

import android.content.Context;

import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;

@Database(entities = {StoredMessage.class}, version = 1, exportSchema = false)
public abstract class ChatDatabase extends RoomDatabase {
    public abstract ChatDao chats();

    public static ChatDatabase open(Context context) {
        return Room.databaseBuilder(context, ChatDatabase.class, "chat").build();
    }
}
