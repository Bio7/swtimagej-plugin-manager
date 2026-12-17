// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Where a plugin comes from: the releases of a GitHub, GitLab or Gitea/Forgejo (e.g. Codeberg) repository,
 * or fixed file links. Immutable.
 */
final class Source {

	enum Type {
		GITHUB, GITLAB, GITEA, URL,
		/** A repository on an unknown host: GitLab or Gitea/Forgejo is detected at first access. */
		AUTO;

		String id() {

			return name().toLowerCase(Locale.ROOT);
		}

		static Type of(String id) throws IOException {

			for(Type t : values()) {
				if(t.id().equalsIgnoreCase(id))
					return t;
			}
			throw new IOException("Unknown source type \"" + id + "\" (expected github, gitlab, gitea or url)");
		}
	}

	private static final Pattern HOST = Pattern.compile("[A-Za-z0-9.-]+(:[0-9]{1,5})?");
	private static final Pattern OWNER_REPO = Pattern.compile("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+");
	private static final Pattern PROJECT_PATH = Pattern.compile("[A-Za-z0-9_.-]+(/[A-Za-z0-9_.-]+)+");
	private static final Pattern FOLDER = Pattern.compile("[A-Za-z0-9_+() -][A-Za-z0-9_.+() -]*");
	final Type type;
	/** Server, e.g. "github.com" or "gitlab.example.org"; null for URL sources. */
	final String host;
	/** "owner/repo" or, for GitLab, "group/subgroup/project"; null for URL sources. */
	final String path;
	/** A fixed release tag, or null for the latest release. */
	final String tag;
	/** Comma separated file name patterns (* and ?) of the release files to install, or null for the default. */
	final String assets;
	/** Subfolder of the plugins folder for the plugin files, or null for the plugins folder itself. */
	final String folder;
	/** URL sources only: the version, may be null. */
	final String version;
	/** URL sources only: the files. */
	final List<Release.Asset> files;

	Source(Type type, String host, String path, String tag, String assets, String folder, String version, List<Release.Asset> files) throws IOException {

		this.type = type;
		this.host = host;
		this.path = path;
		this.tag = blankToNull(tag);
		this.assets = blankToNull(assets);
		this.folder = blankToNull(folder);
		this.version = blankToNull(version);
		this.files = files == null ? List.of() : List.copyOf(files);
		validate();
	}

	private void validate() throws IOException {

		if(type == Type.URL) {
			if(files.isEmpty())
				throw new IOException("A url source needs at least one file");
			for(Release.Asset a : files)
				Http.check(a.url());
		} else {
			if(host == null || !HOST.matcher(host).matches())
				throw new IOException("Invalid host: " + host);
			Pattern p = type == Type.GITLAB || type == Type.AUTO ? PROJECT_PATH : OWNER_REPO;
			if(path == null || !p.matcher(path).matches())
				throw new IOException("Invalid repository \"" + path + "\" for " + type.id());
			for(String segment : path.split("/")) {
				if(segment.equals(".") || segment.equals(".."))
					throw new IOException("Invalid repository \"" + path + "\"");
			}
		}
		if(folder != null && (!FOLDER.matcher(folder).matches() || folder.equals("jars")))
			throw new IOException("Invalid folder: " + folder);
	}

	Source withType(Type newType) throws IOException {

		return new Source(newType, host, path, tag, assets, folder, version, files);
	}

	/** A key that is equal for two sources of the same repository or file, to find duplicates. */
	String key() {

		if(type == Type.URL)
			return files.get(0).url().toLowerCase(Locale.ROOT);
		return (host + "/" + path).toLowerCase(Locale.ROOT);
	}

	String describe() {

		return switch(type) {
			case GITHUB -> "GitHub " + path;
			case GITLAB -> "GitLab " + host + "/" + path;
			case GITEA -> host + "/" + path;
			case AUTO -> host + "/" + path;
			case URL -> files.get(0).url();
		} + (tag != null ? " (" + tag + ")" : "");
	}

	/** The web page of the repository, or of the first file for URL sources. */
	String webUrl() {

		return type == Type.URL ? files.get(0).url() : "https://" + host + "/" + path;
	}

	/* ---------- JSON (catalogs and the registry) ---------- */

	static Source fromJson(Map<String, Object> json) throws IOException {

		Type type = Type.of(Json.string(json, "type") == null ? "" : Json.string(json, "type"));
		String host = Json.string(json, "host");
		String path = Json.string(json, "repo");
		if(path == null)
			path = Json.string(json, "project");
		if(host == null)
			host = switch(type) {
				case GITHUB -> "github.com";
				case GITLAB -> "gitlab.com";
				case GITEA -> "codeberg.org";
				default -> null;
			};
		List<Release.Asset> files = new ArrayList<>();
		if(type == Type.URL) {
			for(Object o : Json.asArray(json.get("files"), "files")) {
				Map<String, Object> f = Json.asObject(o, "a file");
				String url = Json.string(f, "url");
				if(url == null)
					throw new IOException("A file without url");
				String name = Json.string(f, "name");
				if(name == null)
					name = lastSegment(url);
				files.add(new Release.Asset(name, url, Json.string(f, "sha256"), Json.number(f, "size", -1)));
			}
		}
		return new Source(type, host, path, Json.string(json, "tag"), Json.string(json, "asset"), Json.string(json, "folder"), Json.string(json, "version"), files);
	}

	Map<String, Object> toJson() {

		Map<String, Object> json = new LinkedHashMap<>();
		json.put("type", type.id());
		if(type != Type.URL) {
			json.put("host", host);
			json.put("repo", path);
		}
		putIfSet(json, "tag", tag);
		putIfSet(json, "asset", assets);
		putIfSet(json, "folder", folder);
		putIfSet(json, "version", version);
		if(type == Type.URL) {
			List<Object> list = new ArrayList<>();
			for(Release.Asset a : files) {
				Map<String, Object> f = new LinkedHashMap<>();
				f.put("name", a.name());
				f.put("url", a.url());
				putIfSet(f, "sha256", a.sha256());
				list.add(f);
			}
			json.put("files", list);
		}
		return json;
	}

	/* ---------- repository or file URLs typed by the user ---------- */

	private static final java.util.regex.Pattern NAME_VERSION = java.util.regex.Pattern.compile("(.+?)[-_]v?(\\d+(?:\\.\\d+)+(?:[-.][A-Za-z0-9]+)*)\\.[A-Za-z]+");

	/** The version in a file name such as "my-plugin-1.2.0.zip" or "My_Plugin-1.0.jar", or null. */
	static String versionInName(String fileName) {

		java.util.regex.Matcher m = NAME_VERSION.matcher(fileName);
		return m.matches() ? m.group(2) : null;
	}

	/** The name to show for a file: without version and extension ("my-plugin-1.2.0.zip" gives "my-plugin"). */
	static String baseName(String fileName) {

		java.util.regex.Matcher m = NAME_VERSION.matcher(fileName);
		if(m.matches())
			return m.group(1);
		int dot = fileName.lastIndexOf('.');
		return dot > 0 ? fileName.substring(0, dot) : fileName;
	}

	/**
	 * Understands repository and release URLs of GitHub, GitLab (also self-hosted) and Gitea/Forgejo (e.g.
	 * Codeberg), for example {@code https://github.com/owner/repo},
	 * {@code https://github.com/owner/repo/releases/tag/v1.0} or {@code https://gitlab.com/group/project}, and
	 * direct https (or local file:) links to a plugin file (.jar, .ijm, .py, .js, .bsh, .class) or a zip bundle.
	 */
	static Source fromLocation(String location, String assetPattern) throws IOException {

		URI uri = Http.check(location);
		String urlPath = uri.getPath() == null ? "" : uri.getPath();
		String fileName = lastSegment(urlPath);
		if(Installer.isInstallableName(fileName)) {
			Release.Asset file = new Release.Asset(fileName, uri.toString(), null, -1);
			return new Source(Type.URL, null, null, null, null, null, versionInName(fileName), List.of(file));
		}
		if("file".equalsIgnoreCase(uri.getScheme()))
			throw new IOException("A local file must be a plugin file (.jar, .ijm, .py, .js, .bsh or .class) or a zip bundle: " + location);
		String host = uri.getHost().toLowerCase(Locale.ROOT) + (uri.getPort() > 0 ? ":" + uri.getPort() : "");
		String path = trimSlashes(urlPath);
		String tag = null;
		int dash = path.indexOf("/-/"); // GitLab sub pages: group/project/-/releases/v1.0
		boolean gitlabStyle = dash > 0;
		if(gitlabStyle) {
			String rest = path.substring(dash + 3);
			path = path.substring(0, dash);
			if(rest.startsWith("releases/") && rest.length() > 9)
				tag = trimSlashes(rest.substring(9));
		}
		if(path.endsWith(".git"))
			path = path.substring(0, path.length() - 4);
		String[] segments = path.split("/");
		if(!gitlabStyle) {
			// GitHub and Gitea: owner/repo[/releases/tag/<tag>]
			for(int i = 2; i + 2 < segments.length; i++) {
				if(segments[i].equals("releases") && segments[i + 1].equals("tag")) {
					tag = segments[i + 2];
					break;
				}
			}
		}
		Type type;
		if(host.equals("github.com") || host.equals("www.github.com")) {
			host = "github.com";
			type = Type.GITHUB;
		} else if(gitlabStyle || host.contains("gitlab")) {
			type = Type.GITLAB;
		} else if(host.equals("codeberg.org") || host.contains("gitea") || host.contains("forgejo")) {
			type = Type.GITEA;
		} else {
			type = Type.AUTO;
		}
		if(type == Type.GITHUB || type == Type.GITEA || (type == Type.AUTO && segments.length >= 2 && hasReleasesSegment(segments))) {
			if(segments.length < 2)
				throw new IOException("Expected a repository URL like https://" + host + "/owner/repository");
			path = segments[0] + "/" + segments[1];
		}
		if(segments.length < 2 || segments[0].isEmpty())
			throw new IOException("Expected a repository URL like https://" + host + "/owner/repository");
		return new Source(type, host, path, tag, assetPattern, null, null, null);
	}

	private static boolean hasReleasesSegment(String[] segments) {

		for(int i = 2; i < segments.length; i++) {
			if(segments[i].equals("releases"))
				return true;
		}
		return false;
	}

	static String lastSegment(String path) {

		String p = trimSlashes(path == null ? "" : path);
		int q = p.indexOf('?');
		if(q >= 0)
			p = p.substring(0, q);
		int slash = p.lastIndexOf('/');
		return slash < 0 ? p : p.substring(slash + 1);
	}

	private static String trimSlashes(String s) {

		int start = 0, end = s.length();
		while(start < end && s.charAt(start) == '/')
			start++;
		while(end > start && s.charAt(end - 1) == '/')
			end--;
		return s.substring(start, end);
	}

	private static String blankToNull(String s) {

		return s == null || s.isBlank() ? null : s.trim();
	}

	private static void putIfSet(Map<String, Object> json, String key, String value) {

		if(value != null)
			json.put(key, value);
	}

	@Override
	public String toString() {

		return describe();
	}
}
