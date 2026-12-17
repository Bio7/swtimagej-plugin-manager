// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Remembers the answers of the release APIs in {@code plugin-manager/api-cache.json}. GitHub allows 60
 * requests per hour without login, counted for the whole internet connection (all computers of an office or
 * institute together). So answers younger than {@link #FRESH_MS} are reused without a request, older ones
 * are checked with their ETag (a "304 Not Modified" answer does not count against GitHub's limit), and when
 * the limit is reached the last known answer is used.
 */
final class ApiCache {

	static final long FRESH_MS = 10 * 60_000L;
	private static ApiCache current;

	/**
	 * @param status
	 *            200, or 404 for "no release" (remembered too, so missing releases cost no requests)
	 */
	record Entry(String etag, String body, int status, long fetchedAt) {

		boolean isFresh() {

			return System.currentTimeMillis() - fetchedAt < FRESH_MS;
		}
	}

	private final File file;
	private final Map<String, Entry> entries = new LinkedHashMap<>();

	private ApiCache(File file) {
		this.file = file;
	}

	/** Uses the cache file from now on (the manager window calls this). */
	static synchronized void use(File file) {

		ApiCache cache = new ApiCache(file);
		if(file.isFile()) {
			try {
				Map<String, Object> json = Json.asObject(Json.parse(Files.readString(file.toPath(), StandardCharsets.UTF_8)), "cache");
				for(Map.Entry<String, Object> e : json.entrySet()) {
					Map<String, Object> o = Json.asObject(e.getValue(), "entry");
					cache.entries.put(e.getKey(), new Entry(Json.string(o, "etag"), Json.string(o, "body"), (int)Json.number(o, "status", 200), Json.number(o, "fetchedAt", 0)));
				}
			} catch(IOException damaged) {
				cache.entries.clear(); // start again
			}
		}
		current = cache;
	}

	/** The cache in use, or null (no caching, e.g. in tests). */
	static synchronized ApiCache current() {

		return current;
	}

	synchronized Entry get(String url) {

		return entries.get(url);
	}

	synchronized void put(String url, Entry entry) {

		entries.put(url, entry);
		save();
	}

	private void save() {

		Map<String, Object> json = new LinkedHashMap<>();
		for(Map.Entry<String, Entry> e : entries.entrySet()) {
			Map<String, Object> o = new LinkedHashMap<>();
			o.put("etag", e.getValue().etag());
			o.put("status", (long)e.getValue().status());
			o.put("fetchedAt", e.getValue().fetchedAt());
			o.put("body", e.getValue().body());
			json.put(e.getKey(), o);
		}
		try {
			File tmp = new File(file.getPath() + ".tmp");
			Files.writeString(tmp.toPath(), Json.write(json), StandardCharsets.UTF_8);
			Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
		} catch(IOException e) {
			// the cache is an optimisation only
		}
	}
}
