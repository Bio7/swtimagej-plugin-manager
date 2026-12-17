// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * What the manager has installed: for each plugin its version, source and files (with checksums), kept in
 * {@code <ImageJ>/plugin-manager/installed.json}. Files the manager did not install are never removed.
 */
final class Registry {

	enum State {
		INSTALLED,
		/** Files are moved into place at the next start. */
		PENDING_INSTALL,
		/** Files are deleted at the next start. */
		PENDING_REMOVAL;

		String id() {

			return name().toLowerCase(Locale.ROOT).replace('_', '-');
		}

		static State of(String id) {

			for(State s : values()) {
				if(s.id().equals(id))
					return s;
			}
			return INSTALLED;
		}
	}

	/** A file relative to the plugins folder, with "/" separators. */
	record InstalledFile(String path, String sha256) {
	}

	static final class Installed {

		final String id;
		final String name;
		final String version;
		final Source source;
		final List<InstalledFile> files;
		final String installedAt;
		State state;

		Installed(String id, String name, String version, Source source, List<InstalledFile> files, String installedAt, State state) {
			this.id = id;
			this.name = name;
			this.version = version;
			this.source = source;
			this.files = List.copyOf(files);
			this.installedAt = installedAt;
			this.state = state;
		}

		boolean owns(String path) {

			return file(path) != null;
		}

		InstalledFile file(String path) {

			for(InstalledFile f : files) {
				if(f.path().equalsIgnoreCase(path))
					return f;
			}
			return null;
		}
	}

	private final File file;
	private final Map<String, Installed> entries = new TreeMap<>();

	private Registry(File file) {
		this.file = file;
	}

	static Registry load(Home home) throws IOException {

		Registry registry = new Registry(new File(home.stateDir(), "installed.json"));
		if(!registry.file.isFile())
			return registry;
		Map<String, Object> json = Json.asObject(Json.parse(Files.readString(registry.file.toPath(), StandardCharsets.UTF_8)), registry.file.getName());
		Object installed = json.get("installed");
		if(installed == null)
			return registry;
		for(Map.Entry<String, Object> e : Json.asObject(installed, "installed").entrySet()) {
			Map<String, Object> o = Json.asObject(e.getValue(), e.getKey());
			Source source = null;
			if(o.get("source") != null) {
				try {
					source = Source.fromJson(Json.asObject(o.get("source"), "source"));
				} catch(IOException invalid) {
					// keep the entry so its files can still be removed
				}
			}
			List<InstalledFile> files = new ArrayList<>();
			if(o.get("files") != null) {
				for(Object f : Json.asArray(o.get("files"), "files")) {
					Map<String, Object> fo = Json.asObject(f, "a file");
					files.add(new InstalledFile(Json.string(fo, "path"), Json.string(fo, "sha256")));
				}
			}
			registry.entries.put(e.getKey(), new Installed(e.getKey(), Json.string(o, "name"), Json.string(o, "version"), source, files, Json.string(o, "installedAt"), State.of(Json.string(o, "state"))));
		}
		return registry;
	}

	void save() throws IOException {

		Map<String, Object> installed = new LinkedHashMap<>();
		for(Installed i : entries.values()) {
			Map<String, Object> o = new LinkedHashMap<>();
			o.put("name", i.name);
			o.put("version", i.version);
			o.put("state", i.state.id());
			o.put("installedAt", i.installedAt);
			if(i.source != null)
				o.put("source", i.source.toJson());
			List<Object> files = new ArrayList<>();
			for(InstalledFile f : i.files) {
				Map<String, Object> fo = new LinkedHashMap<>();
				fo.put("path", f.path());
				fo.put("sha256", f.sha256());
				files.add(fo);
			}
			o.put("files", files);
			installed.put(i.id, o);
		}
		Map<String, Object> json = new LinkedHashMap<>();
		json.put("format", 1L);
		json.put("installed", installed);
		File tmp = new File(file.getPath() + ".tmp");
		Files.writeString(tmp.toPath(), Json.write(json), StandardCharsets.UTF_8);
		Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
	}

	Installed get(String id) {

		return entries.get(id);
	}

	Collection<Installed> all() {

		return entries.values();
	}

	void put(Installed installed) {

		entries.put(installed.id, installed);
	}

	void remove(String id) {

		entries.remove(id);
	}

	/** The other plugins that installed the same file (e.g. a shared library jar), with their checksum. */
	Map<String, String> otherOwners(String path, String exceptId) {

		Map<String, String> owners = new TreeMap<>();
		for(Installed i : entries.values()) {
			InstalledFile f = i.file(path);
			if(f != null && !i.id.equals(exceptId))
				owners.put(i.id, f.sha256());
		}
		return owners;
	}

	/**
	 * Brings the states up to date after SWTImageJ applied pending operations at its start. Returns true if
	 * anything changed.
	 */
	boolean reconcile(Home home, Pending pending) throws IOException {

		boolean changed = false;
		Iterator<Installed> it = entries.values().iterator();
		while(it.hasNext()) {
			Installed i = it.next();
			if(i.state == State.INSTALLED)
				continue;
			boolean waiting = false;
			for(InstalledFile f : i.files) {
				if(pending.touches(home.pluginFile(f.path())))
					waiting = true;
			}
			if(waiting)
				continue;
			if(i.state == State.PENDING_INSTALL)
				i.state = State.INSTALLED;
			else
				it.remove();
			changed = true;
		}
		return changed;
	}
}
