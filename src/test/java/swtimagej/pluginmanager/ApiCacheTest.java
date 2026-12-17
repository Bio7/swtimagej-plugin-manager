// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Fresh cached answers are used without any request (the repositories here do not exist). */
class ApiCacheTest {

	@TempDir
	Path tmp;

	@AfterEach
	void noCache() {

		ApiCache.use(new File("does-not-exist-" + System.nanoTime() + ".json"));
	}

	@Test
	void freshAnswersNeedNoRequest() throws IOException {

		File file = tmp.resolve("api-cache.json").toFile();
		ApiCache.use(file);
		String body = "{\"tag_name\":\"v2.1.0\",\"html_url\":\"https://github.com/test/x/releases/tag/v2.1.0\",\"assets\":[{\"name\":\"X_Plugin.jar\",\"browser_download_url\":\"https://github.com/test/x/releases/download/v2.1.0/X_Plugin.jar\",\"digest\":\"sha256:abcd\",\"size\":10}]}";
		ApiCache.current().put("https://api.github.com/repos/test/not-a-real-repo/releases/latest", new ApiCache.Entry("\"etag\"", body, 200, System.currentTimeMillis()));
		ApiCache.current().put("https://api.github.com/repos/test/missing/releases/latest", new ApiCache.Entry(null, null, 404, System.currentTimeMillis()));

		ApiCache.use(file); // read back from disk
		Source source = new Source(Source.Type.GITHUB, "github.com", "test/not-a-real-repo", null, null, null, null, null);
		Release release = ReleaseResolver.resolve(source);
		assertEquals("2.1.0", release.version());
		assertEquals("abcd", release.assets().get(0).sha256());

		Source missing = new Source(Source.Type.GITHUB, "github.com", "test/missing", null, null, null, null, null);
		IOException e = assertThrows(IOException.class, () -> ReleaseResolver.resolve(missing));
		assertTrue(e.getMessage().contains("No published release"));
	}
}
