// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Finds the latest (or a tagged) release of a source and the files to install from it, using the public
 * release APIs of GitHub, GitLab and Gitea/Forgejo. No login is needed for public repositories.
 */
final class ReleaseResolver {

	/** The release files installed when a source names no pattern. */
	static final String DEFAULT_ASSETS = "*.jar,*.ijm,*.js,*.py,*.bsh,*.class,*.zip";

	private ReleaseResolver() {
	}

	static Release resolve(Source source) throws IOException {

		return resolve(source, false);
	}

	/** @param revalidate true to ask the servers even if a fresh answer is cached (Refresh) */
	static Release resolve(Source source, boolean revalidate) throws IOException {

		Release release = switch(source.type) {
			case GITHUB -> github(source, revalidate);
			case GITLAB -> gitlab(source, revalidate);
			case GITEA -> gitea(source, revalidate);
			case URL -> new Release(source.version, source.version, source.files, null);
			case AUTO -> resolveDetected(source, revalidate);
		};
		List<Release.Asset> selected = select(release.assets(), source.assets);
		if(selected.isEmpty()) {
			String what = source.assets != null ? "matching \"" + source.assets + "\"" : "(.jar, .ijm, .js, .py, .bsh, .class, or a .zip with a plugins folder)";
			String which = release.tag() != null ? "Release " + release.tag() : "The latest release";
			throw new IOException(which + " of " + source.describe() + " has no plugin files " + what + ".");
		}
		return new Release(release.version(), release.tag(), selected, release.page());
	}

	private static Release resolveDetected(Source source, boolean revalidate) throws IOException {

		return resolve(detect(source), revalidate);
	}

	/** Finds out whether an unknown host runs GitLab or Gitea/Forgejo. */
	static Source detect(Source source) throws IOException {

		if(source.type != Source.Type.AUTO)
			return source;
		try {
			Http.getApiJson("https://" + source.host + "/api/v4/projects/" + encode(source.path), false);
			return source.withType(Source.Type.GITLAB);
		} catch(IOException notGitLab) {
			// try the next kind of server
		}
		try {
			Http.getApiJson("https://" + source.host + "/api/v1/repos/" + source.path, false);
			return source.withType(Source.Type.GITEA);
		} catch(IOException notGitea) {
			throw new IOException("No GitLab or Gitea/Forgejo repository found at " + source.webUrl() + " (private repositories are not supported).");
		}
	}

	private static Release github(Source s, boolean revalidate) throws IOException {

		String url = "https://api.github.com/repos/" + s.path + "/releases/" + (s.tag == null ? "latest" : "tags/" + encode(s.tag));
		Map<String, Object> release;
		try {
			release = Json.asObject(Http.getApiJson(url, revalidate), "the GitHub release");
		} catch(Http.StatusException e) {
			if(e.status == 404)
				throw new IOException("No published " + (s.tag == null ? "release" : "release " + s.tag) + " found for GitHub repository " + s.path + " (or the repository is private).");
			if(e.status == 403 || e.status == 429)
				throw new IOException("GitHub's request limit has been reached: without login GitHub answers 60 requests per hour, shared by all computers of your internet connection (office, institute)." + (Http.hasGitHubToken() ? "" : " Try again later, or set the environment variable GITHUB_TOKEN to a GitHub token (no scopes needed) for 5000 requests per hour."));
			throw e;
		}
		List<Release.Asset> assets = new ArrayList<>();
		Object list = release.get("assets");
		if(list != null) {
			for(Object o : Json.asArray(list, "assets")) {
				Map<String, Object> a = Json.asObject(o, "an asset");
				String digest = Json.string(a, "digest"); // "sha256:<hex>", published by GitHub since 2025
				String sha = digest != null && digest.startsWith("sha256:") ? digest.substring(7) : null;
				assets.add(new Release.Asset(Json.string(a, "name"), Json.string(a, "browser_download_url"), sha, Json.number(a, "size", -1)));
			}
		}
		String tag = Json.string(release, "tag_name");
		return new Release(Versions.normalize(tag), tag, assets, Json.string(release, "html_url"));
	}

	private static Release gitlab(Source s, boolean revalidate) throws IOException {

		String base = "https://" + s.host + "/api/v4/projects/" + encode(s.path) + "/releases";
		Map<String, Object> release;
		try {
			if(s.tag == null) {
				List<Object> releases = Json.asArray(Http.getApiJson(base + "?per_page=1&order_by=released_at&sort=desc", revalidate), "the GitLab releases");
				if(releases.isEmpty())
					throw new IOException("GitLab project " + s.path + " has no releases.");
				release = Json.asObject(releases.get(0), "the GitLab release");
			} else {
				release = Json.asObject(Http.getApiJson(base + "/" + encode(s.tag), revalidate), "the GitLab release");
			}
		} catch(Http.StatusException e) {
			if(e.status == 404)
				throw new IOException("GitLab project " + s.host + "/" + s.path + " was not found (or it is private).");
			throw e;
		}
		List<Release.Asset> assets = new ArrayList<>();
		if(release.get("assets") instanceof Map<?, ?> assetMap && assetMap.get("links") != null) {
			for(Object o : Json.asArray(assetMap.get("links"), "asset links")) {
				Map<String, Object> link = Json.asObject(o, "an asset link");
				String url = Json.string(link, "direct_asset_url");
				if(url == null)
					url = Json.string(link, "url");
				String name = Json.string(link, "name");
				if(name == null || !Installer.isInstallableName(name))
					name = Source.lastSegment(url); // link names are free text, the file name is in the URL
				assets.add(new Release.Asset(name, url, null, -1));
			}
		}
		String tag = Json.string(release, "tag_name");
		String page = null;
		if(release.get("_links") instanceof Map<?, ?> links && links.get("self") instanceof String self)
			page = self;
		return new Release(Versions.normalize(tag), tag, assets, page);
	}

	private static Release gitea(Source s, boolean revalidate) throws IOException {

		String url = "https://" + s.host + "/api/v1/repos/" + s.path + "/releases/" + (s.tag == null ? "latest" : "tags/" + encode(s.tag));
		Map<String, Object> release;
		try {
			release = Json.asObject(Http.getApiJson(url, revalidate), "the release");
		} catch(Http.StatusException e) {
			if(e.status == 404)
				throw new IOException("No published release found for " + s.host + "/" + s.path + " (or the repository is private).");
			throw e;
		}
		List<Release.Asset> assets = new ArrayList<>();
		Object list = release.get("assets");
		if(list != null) {
			for(Object o : Json.asArray(list, "assets")) {
				Map<String, Object> a = Json.asObject(o, "an asset");
				assets.add(new Release.Asset(Json.string(a, "name"), Json.string(a, "browser_download_url"), null, Json.number(a, "size", -1)));
			}
		}
		String tag = Json.string(release, "tag_name");
		return new Release(Versions.normalize(tag), tag, assets, Json.string(release, "html_url"));
	}

	/** Keeps the installable files whose names match the patterns, without -sources and -javadoc jars. */
	static List<Release.Asset> select(List<Release.Asset> assets, String patterns) {

		boolean defaults = patterns == null;
		List<Pattern> include = new ArrayList<>();
		for(String glob : (defaults ? DEFAULT_ASSETS : patterns).split(",")) {
			if(!glob.isBlank())
				include.add(globToRegex(glob.trim()));
		}
		Map<String, Release.Asset> selected = new LinkedHashMap<>();
		for(Release.Asset asset : assets) {
			String name = asset.name();
			if(name == null || asset.url() == null || !Installer.isInstallableName(name))
				continue;
			String lower = name.toLowerCase(Locale.ROOT);
			if(defaults && (lower.endsWith("-sources.jar") || lower.endsWith("-javadoc.jar") || lower.endsWith("-tests.jar")))
				continue;
			// zips: only bundles (checked after the download); no source or documentation archives
			if(defaults && lower.endsWith(".zip") && (lower.contains("-sources") || lower.contains("-src") || lower.contains("-javadoc") || lower.contains("-docs")))
				continue;
			for(Pattern p : include) {
				if(p.matcher(name).matches()) {
					selected.putIfAbsent(name, asset);
					break;
				}
			}
		}
		return new ArrayList<>(selected.values());
	}

	static Pattern globToRegex(String glob) {

		StringBuilder regex = new StringBuilder();
		for(char c : glob.toCharArray()) {
			switch(c) {
				case '*' -> regex.append(".*");
				case '?' -> regex.append('.');
				default -> regex.append(Pattern.quote(String.valueOf(c)));
			}
		}
		return Pattern.compile(regex.toString(), Pattern.CASE_INSENSITIVE);
	}

	private static String encode(String s) {

		return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
	}
}
