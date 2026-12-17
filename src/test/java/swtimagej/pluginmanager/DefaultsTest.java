// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DefaultsTest {

	@TempDir
	Path dir;
	Home home;

	@BeforeEach
	void setUp() throws IOException {

		Files.createDirectories(dir.resolve("plugins"));
		home = new Home(dir.resolve("plugins").toFile());
	}

	private void properties(String text) throws IOException {

		Files.writeString(dir.resolve(Defaults.FILE_NAME), text, StandardCharsets.UTF_8);
	}

	/** A catalog on disk (file: URLs are allowed, e.g. for a company network share). */
	private String catalog(String file, String name, String id, String repo) throws IOException {

		Path p = dir.resolve(file);
		Files.writeString(p, "{\"name\": \"" + name + "\", \"plugins\": [{\"id\": \"" + id + "\", \"name\": \"" + id + "\", \"source\": {\"type\": \"github\", \"repo\": \"" + repo + "\"}}]}", StandardCharsets.UTF_8);
		return p.toUri().toString();
	}

	@Test
	void withoutFileOnlyTheSwtimagejCatalog() {

		Defaults d = Defaults.load(home);
		assertEquals(List.of(Defaults.SWTIMAGEJ_CATALOG), d.catalogs());
		assertEquals(List.of(), d.repositories());
		assertEquals(List.of(), d.files);
	}

	@Test
	void fileNextToThePluginsFolder() throws IOException {

		properties("""
				# shipped with the ACME edition
				name = ACME Imaging
				catalog.1 = https://plugins.acme.example/catalog.json
				repository.2 = https://gitlab.acme.example/imaging/analysis Acme_*.jar
				repository.10 = https://github.com/acme/tools-ten
				repository.1 = https://github.com/acme/swtimagej-tools
				repository.3 = http://insecure.example/repo
				""");
		Defaults d = Defaults.load(home);
		assertEquals("ACME Imaging", d.name);
		assertEquals(List.of(Defaults.SWTIMAGEJ_CATALOG, "https://plugins.acme.example/catalog.json"), d.catalogs());
		// numeric order; the http repository is refused
		assertEquals(List.of("https://github.com/acme/swtimagej-tools", "https://gitlab.acme.example/imaging/analysis Acme_*.jar", "https://github.com/acme/tools-ten"), d.repositories());
		assertEquals(1, d.problems.size(), d.problems.toString());
		assertTrue(d.problems.get(0).contains("repository.3"));
		assertEquals("ACME Imaging", d.items.get(1).from());
	}

	@Test
	void withoutTheSwtimagejCatalog() throws IOException {

		properties("swtimagej.catalog = false\ncatalog.1 = https://plugins.acme.example/catalog.json\n");
		assertEquals(List.of("https://plugins.acme.example/catalog.json"), Defaults.load(home).catalogs());
	}

	@Test
	void fileFromSystemProperty() throws IOException {

		Path elsewhere = dir.resolve("config.properties");
		Files.writeString(elsewhere, "repository.1 = https://github.com/lab/plugin\n", StandardCharsets.UTF_8);
		System.setProperty(Defaults.PROPERTY, elsewhere.toString());
		try {
			Defaults d = Defaults.load(home);
			assertEquals(List.of("https://github.com/lab/plugin"), d.repositories());
			assertEquals("Recommended", d.items.get(1).from());
		} finally {
			System.clearProperty(Defaults.PROPERTY);
		}
	}

	@Test
	void catalogsAndRepositoriesAreMergedAndCanBeTurnedOff() throws IOException {

		String company = catalog("company.json", "ACME plugins", "acme-viewer", "acme/viewer");
		String own = catalog("own.json", "My plugins", "my-filter", "me/filter");
		properties("name = ACME Imaging\nswtimagej.catalog = false\ncatalog.1 = " + company + "\nrepository.1 = https://github.com/acme/tools\nrepository.2 = https://github.com/acme/viewer\n");
		Catalog.saveCatalogText(home, own + "\n");
		Catalog.saveRepositoryText(home, "https://github.com/acme/tools\nhttps://github.com/me/extra\n");
		List<String> errors = new ArrayList<>();
		Map<String, String> names = new LinkedHashMap<>();
		List<Catalog.Entry> entries = Catalog.load(home, Defaults.load(home), errors, names);
		assertEquals(List.of(), errors);
		// company catalog, own catalog, default repository (acme/viewer is already in the company catalog), own repository
		assertEquals(List.of("acme-viewer", "my-filter", "github.com/acme/tools", "github.com/me/extra"), entries.stream().map(Catalog.Entry::id).toList());
		assertEquals("ACME Imaging", entries.get(2).origin());
		assertTrue(entries.get(3).addedByUser());
		assertEquals(List.of("ACME plugins", "My plugins", "ACME Imaging"), List.copyOf(names.values()));
		// the user turns the company catalog off
		Catalog.saveDisabled(home, Set.of(company));
		entries = Catalog.load(home, Defaults.load(home), errors, new LinkedHashMap<>());
		assertEquals(List.of("my-filter", "github.com/acme/tools", "github.com/acme/viewer", "github.com/me/extra"), entries.stream().map(Catalog.Entry::id).toList());
	}

	@Test
	void olderSavedDefaultCatalogIsNotAnOwnCatalog() throws IOException {

		Files.writeString(new File(home.stateDir(), "catalogs.txt").toPath(), Defaults.SWTIMAGEJ_CATALOG + "\n", StandardCharsets.UTF_8);
		assertEquals("", Catalog.catalogText(home));
	}
}
