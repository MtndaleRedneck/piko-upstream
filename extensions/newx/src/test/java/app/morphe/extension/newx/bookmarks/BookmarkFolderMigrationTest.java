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
    }
}
