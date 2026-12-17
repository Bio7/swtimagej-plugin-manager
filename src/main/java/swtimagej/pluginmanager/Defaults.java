// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The plugin sources offered without being added by the user: the SWTImageJ catalog, and the catalogs and
 * repositories of whoever ships SWTImageJ (a company, an institute, a course), read from
 * {@value #FILE_NAME}:
 *
 * <pre>
 * # Shown above the plugins of the repositories below
 * name = ACME Imaging
 * # Also offer the plugins of the SWTImageJ catalog (default: true)
 * swtimagej.catalog = true
 * catalog.1 = https://plugins.acme.example/swtimagej/catalog.json
 * repository.1 = https://github.com/acme/swtimagej-tools
 * repository.2 = https://gitlab.acme.example/imaging/analysis Acme_*.jar
 * </pre>
 *
 * The file is looked for, in this order (all files found are used):
 * <ol>
 * <li>the path in the system property {@value #PROPERTY}, e.g. -Dswtimagej.pluginmanager.config=...
 * in the launcher's .ini or .cfg file,</li>
 * <li>next to the plugins folder (the ImageJ folder),</li>
 * <li>on the class path (in the root of a jar of the application).</li>
 * </ol>
 */
final class Defaults {

	static final String FILE_NAME = "plugin-manager.properties";
	static final String PROPERTY = "swtimagej.pluginmanager.config";
	static final String SWTIMAGEJ_CATALOG = "https://raw.githubusercontent.com/Bio7/swtimagej-plugin-manager/main/catalog.json";
	private static final Pattern NUMBERED = Pattern.compile("(catalog|repository)(?:\\.(.+))?");

	/** A source offered by default; from is who offers it (shown to the user). */
	record Item(String line, boolean catalog, String from) {
	}

	/** The name to show above the plugins of the default repositories, if a file gives one. */
	final String name;
	final List<Item> items;
	/** The files that were read, for the details pane. */
	final List<String> files;
	/** Problems with the files (unreadable, invalid lines). */
	final List<String> problems;

	private Defaults(String name, List<Item> items, List<String> files, List<String> problems) {
		this.name = name;
		this.items = items;
		this.files = files;
		this.problems = problems;
	}

	static Defaults load(Home home) {

		List<String> files = new ArrayList<>();
		List<String> problems = new ArrayList<>();
		List<Properties> configs = new ArrayList<>();
		String path = System.getProperty(PROPERTY);
		if(path != null && !path.isBlank()) {
			File f = new File(path.trim());
			if(!f.isFile())
				problems.add(PROPERTY + ": " + f + " does not exist");
			else
				read(f, configs, files, problems);
		}
		File besidePlugins = new File(home.root, FILE_NAME);
		if(besidePlugins.isFile() && !files.contains(besidePlugins.getAbsolutePath()))
			read(besidePlugins, configs, files, problems);
		try {
			ClassLoader loader = Defaults.class.getClassLoader();
			Enumeration<URL> resources = loader != null ? loader.getResources(FILE_NAME) : Collections.emptyEnumeration();
			for(URL url : Collections.list(resources)) {
				try (InputStream in = url.openStream(); Reader r = new InputStreamReader(in, StandardCharsets.UTF_8)) {
					Properties p = new Properties();
					p.load(r);
					configs.add(p);
					files.add(url.toString());
				} catch(IOException e) {
					problems.add(url + ": " + e.getMessage());
				}
			}
		} catch(IOException e) {
			problems.add(FILE_NAME + ": " + e.getMessage());
		}
		return of(configs, files, problems);
	}

	/** Without any file: only the SWTImageJ catalog. */
	static Defaults builtIn() {

		return of(List.of(), List.of(), new ArrayList<>());
	}

	static Defaults of(List<Properties> configs, List<String> files, List<String> problems) {

		String name = null;
		boolean swtimagej = true;
		List<Item> items = new ArrayList<>();
		for(Properties p : configs) {
			String n = p.getProperty("name", "").strip();
			if(name == null && !n.isEmpty())
				name = n;
			if("false".equalsIgnoreCase(p.getProperty("swtimagej.catalog", "").strip()))
				swtimagej = false;
		}
		if(swtimagej)
			items.add(new Item(SWTIMAGEJ_CATALOG, true, "SWTImageJ"));
		for(Properties p : configs) {
			String n = p.getProperty("name", "").strip();
			String from = n.isEmpty() ? "Recommended" : n;
			List<String> keys = new ArrayList<>(p.stringPropertyNames());
			keys.sort(Defaults::compareKeys);
			for(String key : keys) {
				Matcher m = NUMBERED.matcher(key);
				String value = p.getProperty(key).strip();
				if(!m.matches() || value.isEmpty())
					continue;
				boolean catalog = m.group(1).equals("catalog");
				try {
					if(catalog)
						Http.check(value);
					else
						Catalog.fromRepositoryLine(value);
				} catch(IOException e) {
					problems.add(FILE_NAME + ", " + key + ": " + e.getMessage());
					continue;
				}
				if(items.stream().noneMatch(i -> i.line().equals(value)))
					items.add(new Item(value, catalog, from));
			}
		}
		return new Defaults(name, List.copyOf(items), List.copyOf(files), problems);
	}

	List<String> catalogs() {

		return items.stream().filter(Item::catalog).map(Item::line).toList();
	}

	List<String> repositories() {

		return items.stream().filter(i -> !i.catalog()).map(Item::line).toList();
	}

	private static void read(File f, List<Properties> configs, List<String> files, List<String> problems) {

		try (Reader r = Files.newBufferedReader(f.toPath(), StandardCharsets.UTF_8)) {
			Properties p = new Properties();
			p.load(r);
			configs.add(p);
			files.add(f.getAbsolutePath());
		} catch(IOException | IllegalArgumentException e) {
			problems.add(f + ": " + e.getMessage());
		}
	}

	/** catalog, catalog.1, catalog.2, ..., catalog.10 (numbers in numeric order). */
	private static int compareKeys(String a, String b) {

		String[] pa = a.split("\\."), pb = b.split("\\.");
		for(int i = 0; i < Math.min(pa.length, pb.length); i++) {
			int c = pa[i].matches("\\d{1,9}") && pb[i].matches("\\d{1,9}") ? Integer.compare(Integer.parseInt(pa[i]), Integer.parseInt(pb[i])) : pa[i].compareTo(pb[i]);
			if(c != 0)
				return c;
		}
		return Integer.compare(pa.length, pb.length);
	}
}
