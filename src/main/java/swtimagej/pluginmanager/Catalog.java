// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The plugins offered for installation. They come from catalogs (JSON files at https URLs) and from
 * repositories: those offered by default (see {@link Defaults}) unless the user turned them off (listed in
 * {@code plugin-manager/disabled.txt}), and those the user added ({@code plugin-manager/catalogs.txt} and
 * {@code plugin-manager/repositories.txt}, one per line).
 */
final class Catalog {

	static final String DEFAULT_CATALOG = Defaults.SWTIMAGEJ_CATALOG;
	private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._/:-]*");

	/**
	 * A plugin that can be installed.
	 *
	 * @param origin
	 *            the catalog URL it was listed in, or null if the user added the repository
	 */
	record Entry(String id, String name, String description, String homepage, Source source, String origin) {

		boolean addedByUser() {

			return origin == null;
		}
	}

	private Catalog() {
	}

	/** The catalogs to read: the default ones that are not turned off, then the user's. */
	static List<String> catalogUrls(Home home, Defaults defaults) throws IOException {

		Set<String> disabled = disabled(home);
		LinkedHashSet<String> urls = new LinkedHashSet<>();
		for(String url : defaults.catalogs()) {
			if(!disabled.contains(url))
				urls.add(url);
		}
		urls.addAll(lines(catalogText(home)));
		return new ArrayList<>(urls);
	}

	/** The default sources the user turned off. */
	static Set<String> disabled(Home home) throws IOException {

		File f = new File(home.stateDir(), "disabled.txt");
		return f.isFile() ? new LinkedHashSet<>(lines(f)) : new LinkedHashSet<>();
	}

	/** The catalogs the user added (without the default catalog, which older versions saved here). */
	static String catalogText(Home home) throws IOException {

		File f = new File(home.stateDir(), "catalogs.txt");
		if(!f.isFile())
			return "";
		List<String> own = new ArrayList<>(lines(f));
		own.remove(DEFAULT_CATALOG);
		return own.isEmpty() ? "" : String.join("\n", own) + "\n";
	}

	static void saveCatalogText(Home home, String text) throws IOException {

		for(String line : lines(text))
			Http.check(line);
		Files.writeString(new File(home.stateDir(), "catalogs.txt").toPath(), text.strip() + "\n", StandardCharsets.UTF_8);
	}

	static void saveDisabled(Home home, Set<String> disabled) throws IOException {

		Files.writeString(new File(home.stateDir(), "disabled.txt").toPath(), "# Sources offered by default that are turned off\n" + String.join("\n", disabled) + "\n", StandardCharsets.UTF_8);
	}

	static String repositoryText(Home home) throws IOException {

		File f = new File(home.stateDir(), "repositories.txt");
		return f.isFile() ? Files.readString(f.toPath(), StandardCharsets.UTF_8) : "";
	}

	static void saveRepositoryText(Home home, String text) throws IOException {

		for(String line : lines(text))
			fromRepositoryLine(line);
		Files.writeString(new File(home.stateDir(), "repositories.txt").toPath(), text.strip() + "\n", StandardCharsets.UTF_8);
	}

	/** Adds a repository (or file) URL with an optional file pattern; returns its entry. */
	static Entry addRepository(Home home, String url, String assetPattern) throws IOException {

		String line = url.trim() + (assetPattern == null || assetPattern.isBlank() ? "" : " " + assetPattern.trim());
		Entry entry = fromRepositoryLine(line);
		String text = repositoryText(home);
		for(String existing : lines(text)) {
			if(fromRepositoryLine(existing).id().equalsIgnoreCase(entry.id()))
				return entry; // already listed
		}
		saveRepositoryText(home, text.strip() + "\n" + line);
		return entry;
	}

	/**
	 * Loads all entries; problems with single catalogs or entries are added to errors.
	 *
	 * @param names
	 *            receives the group headings by origin, in order: the "name" of each catalog that was read (by
	 *            URL), then who offers the default repositories
	 */
	static List<Entry> load(Home home, Defaults defaults, List<String> errors, Map<String, String> names) throws IOException {

		Map<String, Entry> byId = new LinkedHashMap<>();
		Map<String, String> sourceKeys = new LinkedHashMap<>();
		for(String url : catalogUrls(home, defaults)) {
			try {
				Map<String, Object> json = Json.asObject(Http.getJson(url), "the catalog");
				String name = Json.string(json, "name");
				names.put(url, name != null && !name.isBlank() ? name : Source.lastSegment(url));
				for(Object o : Json.asArray(json.get("plugins"), "plugins")) {
					try {
						Entry e = parseEntry(Json.asObject(o, "a plugin"), url);
						if(byId.putIfAbsent(e.id(), e) == null)
							sourceKeys.put(e.source().key(), e.id());
					} catch(IOException invalid) {
						errors.add("Catalog " + url + ": " + invalid.getMessage());
					}
				}
			} catch(IOException e) {
				errors.add("Catalog " + url + ": " + e.getMessage());
			}
		}
		Set<String> disabled = disabled(home);
		for(Defaults.Item item : defaults.items) {
			if(item.catalog() || disabled.contains(item.line()))
				continue;
			try {
				Entry r = fromRepositoryLine(item.line());
				Entry e = new Entry(r.id(), r.name(), r.description(), r.homepage(), r.source(), item.from());
				if(!sourceKeys.containsKey(e.source().key()) && byId.putIfAbsent(e.id(), e) == null) {
					sourceKeys.put(e.source().key(), e.id());
					names.putIfAbsent(item.from(), item.from());
				}
			} catch(IOException invalid) {
				errors.add("Repository " + item.line() + ": " + invalid.getMessage());
			}
		}
		for(String line : lines(repositoryText(home))) {
			try {
				Entry e = fromRepositoryLine(line);
				if(!sourceKeys.containsKey(e.source().key())) // already offered by a catalog or by default
					byId.putIfAbsent(e.id(), e);
			} catch(IOException invalid) {
				errors.add("Repository " + line + ": " + invalid.getMessage());
			}
		}
		return new ArrayList<>(byId.values());
	}

	static Entry parseEntry(Map<String, Object> json, String origin) throws IOException {

		String id = Json.string(json, "id");
		if(id == null || !ID.matcher(id).matches())
			throw new IOException("Missing or invalid id: " + id);
		String name = Json.string(json, "name");
		Source source = Source.fromJson(Json.asObject(json.get("source"), "the source of " + id));
		return new Entry(id, name != null ? name : id, Json.string(json, "description"), Json.string(json, "homepage"), source, origin);
	}

	/** "url [file patterns]" */
	static Entry fromRepositoryLine(String line) throws IOException {

		String[] parts = line.trim().split("\\s+", 2);
		Source source = Source.fromLocation(parts[0], parts.length > 1 ? parts[1] : null);
		String id = source.key();
		String name = source.type == Source.Type.URL ? Source.baseName(source.files.get(0).name()) : Source.lastSegment(source.path);
		return new Entry(id, name, null, source.webUrl(), source, null);
	}

	private static List<String> lines(File f) throws IOException {

		return lines(Files.readString(f.toPath(), StandardCharsets.UTF_8));
	}

	private static List<String> lines(String text) {

		List<String> result = new ArrayList<>();
		for(String line : text.split("\\R")) {
			String l = line.strip();
			if(!l.isEmpty() && !l.startsWith("#"))
				result.add(l);
		}
		return result;
	}
}
