// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.function.LongConsumer;

/**
 * Downloads over https only (local file: URLs are allowed too, for catalogs and plugins on disk). Redirects
 * are followed, but never from https to http.
 */
final class Http {

	static final String USER_AGENT = "SWTImageJ-PluginManager";
	private static final long MAX_TEXT = 16L << 20; // catalogs and API answers
	private static final long MAX_FILE = 2L << 30; // plugin files
	private static final HttpClient CLIENT = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build();
	private static final HttpClient NO_REDIRECTS = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(20)).build();

	private Http() {
	}

	/** An HTTP answer other than 2xx. */
	static final class StatusException extends IOException {

		private static final long serialVersionUID = 1L;
		final int status;

		StatusException(int status, URI uri) {
			super("HTTP " + status + " for " + uri);
			this.status = status;
		}
	}

	static String getText(String url) throws IOException {

		URI uri = check(url);
		if("file".equals(uri.getScheme())) {
			Path path = Path.of(uri);
			if(Files.size(path) > MAX_TEXT)
				throw new IOException("File too large: " + url);
			return Files.readString(path, StandardCharsets.UTF_8);
		}
		String accept = "api.github.com".equals(uri.getHost()) ? "application/vnd.github+json" : "application/json, text/plain, */*";
		HttpResponse<InputStream> response = send(request(uri).header("Accept", accept).GET().build());
		try (InputStream in = response.body()) {
			checkStatus(response);
			byte[] data = in.readNBytes((int)MAX_TEXT + 1);
			if(data.length > MAX_TEXT)
				throw new IOException("Answer too large: " + url);
			return new String(data, StandardCharsets.UTF_8);
		}
	}

	static Object getJson(String url) throws IOException {

		return Json.parse(getText(url));
	}

	/**
	 * A request to a release API (GitHub, GitLab, Gitea), answered from the {@link ApiCache} when possible.
	 *
	 * @param revalidate
	 *            true to ask the server even if the cached answer is fresh (the Refresh button)
	 */
	static Object getApiJson(String url, boolean revalidate) throws IOException {

		URI uri = check(url);
		if("file".equals(uri.getScheme()))
			return getJson(url);
		ApiCache cache = ApiCache.current();
		ApiCache.Entry cached = cache == null ? null : cache.get(url);
		if(cached != null && !revalidate && cached.isFresh())
			return answer(cached, uri);
		String token = githubToken(uri);
		HttpRequest.Builder request = request(uri).header("Accept", "api.github.com".equals(uri.getHost()) ? "application/vnd.github+json" : "application/json").GET();
		if(cached != null && cached.etag() != null)
			request.header("If-None-Match", cached.etag());
		if(token != null)
			request.header("Authorization", "Bearer " + token);
		// A token is never sent along a redirect to another server
		HttpResponse<InputStream> response = send(request.build(), token != null ? NO_REDIRECTS : CLIENT);
		try (InputStream in = response.body()) {
			int status = response.statusCode();
			if(status == 304 && cached != null) {
				cache.put(url, new ApiCache.Entry(cached.etag(), cached.body(), cached.status(), System.currentTimeMillis()));
				return answer(cached, uri);
			}
			if(status == 404 && cache != null) {
				cache.put(url, new ApiCache.Entry(null, null, 404, System.currentTimeMillis()));
				throw new StatusException(404, uri);
			}
			try {
				checkStatus(response);
			} catch(StatusException e) {
				if(cached != null && (e.status == 403 || e.status == 429))
					return answer(cached, uri); // request limit reached: the last known answer
				throw e;
			}
			byte[] data = in.readNBytes((int)MAX_TEXT + 1);
			if(data.length > MAX_TEXT)
				throw new IOException("Answer too large: " + url);
			String body = new String(data, StandardCharsets.UTF_8);
			Object json = Json.parse(body);
			if(cache != null)
				cache.put(url, new ApiCache.Entry(response.headers().firstValue("ETag").orElse(null), body, 200, System.currentTimeMillis()));
			return json;
		}
	}

	private static Object answer(ApiCache.Entry cached, URI uri) throws IOException {

		if(cached.status() == 404)
			throw new StatusException(404, uri);
		return Json.parse(cached.body());
	}

	/** GITHUB_TOKEN (optional, raises GitHub's limit to 5000 requests per hour); only for api.github.com. */
	private static String githubToken(URI uri) {

		if(!"api.github.com".equals(uri.getHost()) || !"https".equalsIgnoreCase(uri.getScheme()))
			return null;
		String token = System.getenv("GITHUB_TOKEN");
		return token == null || token.isBlank() ? null : token.trim();
	}

	static boolean hasGitHubToken() {

		String token = System.getenv("GITHUB_TOKEN");
		return token != null && !token.isBlank();
	}

	/**
	 * Downloads url to target and returns the SHA-256 checksum (hex) of what was written.
	 *
	 * @param progress
	 *            receives the number of bytes read so far, may be null
	 */
	static String download(String url, Path target, LongConsumer progress) throws IOException {

		URI uri = check(url);
		InputStream in;
		if("file".equals(uri.getScheme())) {
			in = Files.newInputStream(Path.of(uri));
		} else {
			HttpResponse<InputStream> response = send(request(uri).header("Accept", "*/*").GET().build());
			try {
				checkStatus(response);
			} catch(IOException e) {
				response.body().close();
				throw e;
			}
			in = response.body();
		}
		MessageDigest digest = sha256();
		try (InputStream input = in; OutputStream out = Files.newOutputStream(target)) {
			byte[] buffer = new byte[64 * 1024];
			long total = 0;
			int n;
			while((n = input.read(buffer)) > 0) {
				total += n;
				if(total > MAX_FILE)
					throw new IOException("File larger than " + (MAX_FILE >> 20) + " MB: " + url);
				digest.update(buffer, 0, n);
				out.write(buffer, 0, n);
				if(progress != null)
					progress.accept(total);
				if(Thread.currentThread().isInterrupted())
					throw new InterruptedIOException("Download cancelled");
			}
		}
		return HexFormat.of().formatHex(digest.digest());
	}

	static String sha256(Path file) throws IOException {

		MessageDigest digest = sha256();
		try (InputStream in = Files.newInputStream(file)) {
			byte[] buffer = new byte[64 * 1024];
			int n;
			while((n = in.read(buffer)) > 0)
				digest.update(buffer, 0, n);
		}
		return HexFormat.of().formatHex(digest.digest());
	}

	/** Accepts https: and file: URLs only. */
	static URI check(String url) throws IOException {

		URI uri;
		try {
			uri = new URI(url.trim());
		} catch(Exception e) {
			throw new IOException("Not a valid URL: " + url);
		}
		String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
		if(!scheme.equals("https") && !scheme.equals("file"))
			throw new IOException("Only https:// URLs are allowed (or file: for local files): " + url);
		if(scheme.equals("https") && (uri.getHost() == null || uri.getHost().isEmpty()))
			throw new IOException("URL without host: " + url);
		return uri;
	}

	private static HttpRequest.Builder request(URI uri) {

		return HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(2)).header("User-Agent", USER_AGENT);
	}

	private static HttpResponse<InputStream> send(HttpRequest request) throws IOException {

		return send(request, CLIENT);
	}

	private static HttpResponse<InputStream> send(HttpRequest request, HttpClient client) throws IOException {

		try {
			return client.send(request, HttpResponse.BodyHandlers.ofInputStream());
		} catch(InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new InterruptedIOException("Cancelled");
		}
	}

	private static void checkStatus(HttpResponse<?> response) throws IOException {

		if(!"https".equalsIgnoreCase(response.uri().getScheme()))
			throw new IOException("Redirected to a non-https URL: " + response.uri());
		int status = response.statusCode();
		if(status < 200 || status > 299)
			throw new StatusException(status, response.request().uri());
	}

	private static MessageDigest sha256() {

		try {
			return MessageDigest.getInstance("SHA-256");
		} catch(NoSuchAlgorithmException e) {
			throw new IllegalStateException(e); // every JVM has SHA-256
		}
	}
}
