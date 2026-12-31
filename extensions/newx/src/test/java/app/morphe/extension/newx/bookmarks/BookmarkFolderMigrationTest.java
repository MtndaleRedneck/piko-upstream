package app.morphe.extension.newx.bookmarks;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
public class BookmarkFolderMigrationTest {
    /** Folders saved by earlier builds (JSON file) must survive the move to the database. */
    @Test
    public void foldersFromTheOldJsonFileCarryOver() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        File legacy = new File(context.getFilesDir(), "piko_newx_bookmark_folders.json");
        String json = "{\"version\":1,\"folders\":["
                + "{\"id\":\"a\",\"name\":\"Art\",\"createdAtMillis\":2,\"postIds\":[\"12345\"]},"
                + "{\"id\":\"r\",\"name\":\"Reading\",\"createdAtMillis\":1,\"postIds\":[\"12345\",\"999\"]}],"
                + "\"posts\":{"
                + "\"12345\":{\"text\":\"Hello\",\"savedAtMillis\":5,\"authorName\":\"Alice\","
                + "\"nativePostJson\":\"{}\",\"media\":[{\"url\":\"https://x/1.jpg\",\"kind\":\"photo\"}]},"
                + "\"999\":{\"text\":\"Second\",\"savedAtMillis\":6}}}";
        Files.write(legacy.toPath(), json.getBytes(StandardCharsets.UTF_8));

        BookmarkFolderStore store = BookmarkFolderStore.shared();
        List<BookmarkFolderStore.BookmarkFolder> folders = store.folders(context);

        assertEquals(2, folders.size());
        assertEquals("Art", folders.get(0).getName());
        assertEquals("Reading", folders.get(1).getName());
        assertEquals(2, store.postsInFolder(context, "r").size());
        assertEquals("Hello", store.postsInFolder(context, "a").get(0).getText());
        assertEquals("Alice", store.postsInFolder(context, "a").get(0).getAuthorName());
        assertTrue("the old file stays as a fallback", legacy.exists());

        // Export closes the database helper; later writes must still reach the disk.
        java.io.ByteArrayOutputStream backup = new java.io.ByteArrayOutputStream();
        store.exportDatabase(context, backup);
        assertTrue(backup.size() > 0);
        org.junit.Assert.assertNotNull(store.createFolder(context, "After export"));
        assertEquals(3, store.folders(context).size());
        try (android.database.sqlite.SQLiteDatabase db = android.database.sqlite.SQLiteDatabase.openDatabase(
                context.getDatabasePath("piko_newx_bookmark_folders.db").getPath(), null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY)) {
            assertEquals(3, android.database.DatabaseUtils.queryNumEntries(db, "folders"));
        }

        // A JSON backup from an earlier build still imports.
        String old = "{\"folders\":[{\"id\":\"z\",\"name\":\"From backup\",\"postIds\":[\"777\"]}],"
                + "\"posts\":{\"777\":{\"text\":\"Saved\",\"savedAtMillis\":7}}}";
        BookmarkFolderStore.ImportSummary summary = store.importDatabase(context,
                new java.io.ByteArrayInputStream(old.getBytes(StandardCharsets.UTF_8)));
        assertEquals(1, summary.getFoldersAdded());
        assertEquals(1, summary.getPostsAdded());
        assertEquals("Saved", store.postsInFolder(context, "z").get(0).getText());
        // A hand-saved copy with a byte order mark still imports, and an older one does not overwrite.
        String older = "\uFEFF\n" + old.replace("\"Saved\",\"savedAtMillis\":7", "\"Stale\",\"savedAtMillis\":3");
        org.junit.Assert.assertNotNull(store.importDatabase(context,
                new java.io.ByteArrayInputStream(older.getBytes(StandardCharsets.UTF_8))));
        assertEquals("Saved", store.postsInFolder(context, "z").get(0).getText());
        // And the database backup made above imports too.
        org.junit.Assert.assertNotNull(store.importDatabase(context,
                new java.io.ByteArrayInputStream(backup.toByteArray())));
    }
}
