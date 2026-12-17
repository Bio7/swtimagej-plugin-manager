// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InstallerTest {

	@TempDir
	Path tmp;
	private Home home;
	private Path downloads;
	private final List<String> confirmations = new ArrayList<>();
	private boolean answer = true;
	private final Installer.Ui ui = new Installer.Ui() {

		@Override
		public void status(String text, double fraction) {

		}

		@Override
		public boolean confirm(String title, String message) {

			confirmations.add(title);
			return answer;
		}
	};

	@BeforeEach
	void setUp() throws IOException {

		Path plugins = Files.createDirectories(tmp.resolve("ImageJ/plugins"));
		downloads = Files.createDirectories(tmp.resolve("downloads"));
		home = new Home(plugins.toFile());
	}

	@Test
	void installUpdateAndRemove() throws IOException {

		Path plugin1 = jar("My_Plugin-1.0.jar", "v1", false);
		Path lib = jar("library.jar", "lib", false);
		Path unnamedPlugin = jar("other-plugin.jar", "p", true);
		Catalog.Entry entry = entry("my", plugin1, lib, unnamedPlugin);
		Release release = ReleaseResolver.resolve(entry.source());

		Registry registry = Registry.load(home);
		Installer.Result result = new Installer(home, registry, ui).install(entry, release);
		assertTrue(result.done());
		assertFalse(result.restartRequired());
		assertTrue(plugin("My_Plugin-1.0.jar").isFile());
		assertTrue(plugin("jars/library.jar").isFile(), "a jar without _ is a library");
		assertTrue(plugin("other-plugin_.jar").isFile(), "a jar with plugins.config gets an _");
		assertEquals(Registry.State.INSTALLED, Registry.load(home).get("my").state);
		assertNoStagingLeft();

		// Update: the file name changes, the old jar must go
		Path plugin2 = jar("My_Plugin-2.0.jar", "v2", false);
		Catalog.Entry entry2 = entry("my", plugin2, lib, unnamedPlugin);
		registry = Registry.load(home);
		result = new Installer(home, registry, ui).install(entry2, ReleaseResolver.resolve(entry2.source()));
		assertTrue(result.done());
		assertFalse(plugin("My_Plugin-1.0.jar").exists());
		assertTrue(plugin("My_Plugin-2.0.jar").isFile());
		assertEquals(3, Registry.load(home).get("my").files.size());

		// Remove
		registry = Registry.load(home);
		result = new Installer(home, registry, ui).uninstall(registry.get("my"));
		assertTrue(result.done());
		assertFalse(plugin("My_Plugin-2.0.jar").exists());
		assertFalse(plugin("jars/library.jar").exists());
		assertFalse(plugin("other-plugin_.jar").exists());
		assertNull(Registry.load(home).get("my"));
		assertEquals(0, home.plugins.toPath().resolve("jars").toFile().list().length);
	}

	@Test
	void wrongChecksumInstallsNothing() throws IOException {

		Path plugin = jar("My_Plugin.jar", "x", false);
		Release.Asset bad = new Release.Asset("My_Plugin.jar", plugin.toUri().toString(), "00".repeat(32), -1);
		Source source = new Source(Source.Type.URL, null, null, null, null, null, "1.0", List.of(bad));
		Catalog.Entry entry = new Catalog.Entry("bad", "Bad", null, null, source, "test");
		Registry registry = Registry.load(home);
		IOException e = assertThrows(IOException.class, () -> new Installer(home, registry, ui).install(entry, ReleaseResolver.resolve(source)));
		assertTrue(e.getMessage().contains("checksum"));
		assertFalse(plugin("My_Plugin.jar").exists());
		assertNull(Registry.load(home).get("bad"));
		assertNoStagingLeft();
	}

	@Test
	void sharedLibraryIsKeptUntilTheLastUserIsRemoved() throws IOException {

		Path lib = jar("shared.jar", "same", false);
		Catalog.Entry a = entry("a", jar("A_.jar", "a", false), lib);
		Catalog.Entry b = entry("b", jar("B_.jar", "b", false), lib);
		Registry registry = Registry.load(home);
		Installer installer = new Installer(home, registry, ui);
		installer.install(a, ReleaseResolver.resolve(a.source()));
		installer.install(b, ReleaseResolver.resolve(b.source()));
		installer.uninstall(registry.get("a"));
		assertTrue(plugin("jars/shared.jar").isFile(), "b still uses it");
		installer.uninstall(registry.get("b"));
		assertFalse(plugin("jars/shared.jar").exists());
	}

	@Test
	void foreignFilesNeedConfirmation() throws IOException {

		Files.writeString(home.plugins.toPath().resolve("Mine_.jar"), "the user's own file");
		Catalog.Entry entry = entry("x", jar("Mine_.jar", "new", false));
		answer = true;
		confirmations.clear();
		Registry registry = Registry.load(home);
		// first confirmation (install) yes, second (replace foreign file) no
		Installer installer = new Installer(home, registry, new Installer.Ui() {

			int calls;

			@Override
			public void status(String text, double fraction) {

			}

			@Override
			public boolean confirm(String title, String message) {

				return calls++ == 0;
			}
		});
		Installer.Result result = installer.install(entry, ReleaseResolver.resolve(entry.source()));
		assertFalse(result.done());
		assertEquals("the user's own file", Files.readString(home.plugins.toPath().resolve("Mine_.jar")));
	}

	@Test
	void lockedJarIsReplacedAtTheNextStart() throws IOException {

		assumeTrue(System.getProperty("os.name").startsWith("Windows"), "only Windows locks open files");
		Catalog.Entry v1 = entry("locked", jar("Locked_.jar", "v1", false));
		Registry registry = Registry.load(home);
		new Installer(home, registry, ui).install(v1, ReleaseResolver.resolve(v1.source()));
		Catalog.Entry v2 = entry("locked", jar("Locked_.jar", "v2", false));
		File installed = plugin("Locked_.jar");
		try (ZipFile open = new ZipFile(installed)) { // like a loaded plugin
			Installer.Result result = new Installer(home, registry, ui).install(v2, ReleaseResolver.resolve(v2.source()));
			assertTrue(result.restartRequired());
			assertEquals("v1", content(installed), "nothing changed now");
			assertEquals(Registry.State.PENDING_INSTALL, Registry.load(home).get("locked").state);
			assertTrue(home.pendingFile().isFile());
		}
		// "next start": SWTImageJ (or the manager) applies the pending file
		Pending pending = Pending.load(home);
		assertEquals(1, pending.apply());
		assertFalse(home.pendingFile().exists());
		assertEquals("v2", content(installed));
		registry = Registry.load(home);
		assertTrue(registry.reconcile(home, Pending.load(home)));
		assertEquals(Registry.State.INSTALLED, registry.get("locked").state);
	}

	@Test
	void pendingOperationsStayInsideThePluginsFolder() throws IOException {

		File outside = tmp.resolve("important.txt").toFile();
		Files.writeString(outside.toPath(), "keep");
		Files.writeString(home.pendingFile().toPath(), "delete\t" + outside.getAbsolutePath() + "\n");
		Pending.load(home).apply();
		assertTrue(outside.exists());
		assertThrows(IOException.class, () -> home.pluginFile("../important.txt"));
		assertThrows(IOException.class, () -> home.pluginFile("sub/.hidden"));
		assertNotNull(home.pluginFile("jars/x.jar"));
	}

	@Test
	void bundleZipIsInstalledWithItsLayout() throws IOException {

		Path lib = jar("library.jar", "lib", false);
		Path plugin = jar("My_Plugin.jar", "v1", false);
		Path bundle = zip("my-plugin-1.0.zip", "my-plugin-1.0/", lib, plugin, "my-plugin-1.0/plugins/jars/library.jar", "my-plugin-1.0/plugins/My_Plugin.jar");
		// the release also has the plugin jar next to the zip, and a zip with examples only
		Path examples = zip("examples.zip", "", lib, null, "images/a.tif", null);
		Catalog.Entry entry = entry("bundle", bundle, jar("My_Plugin.jar", "other build", false), examples);
		Registry registry = Registry.load(home);
		Installer.Result result = new Installer(home, registry, ui).install(entry, ReleaseResolver.resolve(entry.source()));
		assertTrue(result.done());
		assertEquals("v1", content(plugin("My_Plugin.jar")), "the bundle's copy wins over the loose jar");
		assertEquals("lib", content(plugin("jars/library.jar")));
		assertFalse(plugin("my-plugin-1.0.zip").exists(), "the bundle itself is not installed");
		assertFalse(plugin("examples.zip").exists(), "a zip without plugins folder is not installed");
		assertFalse(home.plugins.toPath().resolve("README.md").toFile().exists());
		Registry.Installed installed = Registry.load(home).get("bundle");
		assertEquals(List.of("My_Plugin.jar", "jars/library.jar"), installed.files.stream().map(Registry.InstalledFile::path).sorted().toList());
		assertNoStagingLeft();

		// update with a smaller bundle: the file that is gone is removed
		Path bundle2 = zip("my-plugin-2.0.zip", "", plugin, null, "plugins/My_Plugin.jar", null);
		Catalog.Entry entry2 = entry("bundle", bundle2);
		registry = Registry.load(home);
		new Installer(home, registry, ui).install(entry2, ReleaseResolver.resolve(entry2.source()));
		assertTrue(plugin("My_Plugin.jar").isFile());
		assertFalse(plugin("jars/library.jar").exists());

		registry = Registry.load(home);
		new Installer(home, registry, ui).uninstall(registry.get("bundle"));
		assertFalse(plugin("My_Plugin.jar").exists());
	}

	@Test
	void bundleWithUnsafeNamesInstallsNothing() throws IOException {

		Path plugin = jar("Evil_.jar", "x", false);
		Path bundle = zip("evil.zip", "", plugin, plugin, "plugins/Evil_.jar", "plugins/../../outside.jar");
		Catalog.Entry entry = entry("evil", bundle);
		Registry registry = Registry.load(home);
		assertThrows(IOException.class, () -> new Installer(home, registry, ui).install(entry, ReleaseResolver.resolve(entry.source())));
		assertFalse(plugin("Evil_.jar").exists());
		assertFalse(tmp.resolve("ImageJ/outside.jar").toFile().exists());
		assertNull(Registry.load(home).get("evil"));
		assertNoStagingLeft();
	}

	@Test
	void bundleRoot() throws IOException {

		Path f = jar("a.jar", "a", false);
		assertEquals("", Bundle.root(zip("a.zip", "", f, null, "plugins/a.jar", null)));
		assertEquals("top/", Bundle.root(zip("b.zip", "", f, null, "top/plugins/a.jar", null)));
		assertNull(Bundle.root(zip("c.zip", "", f, null, "a/b/plugins/a.jar", null)), "only one top folder");
		assertNull(Bundle.root(zip("d.zip", "", f, null, "myplugins/a.jar", null)));
		assertNull(Bundle.root(f.resolveSibling("missing.zip")));
	}

	/* ---------- helpers ---------- */

	/** A zip with README.md (below top) and up to two files at the given entry names. */
	private Path zip(String name, String top, Path file1, Path file2, String entry1, String entry2) throws IOException {

		Path dir = Files.createDirectories(downloads.resolve(String.valueOf(System.nanoTime())));
		Path zip = dir.resolve(name);
		try (OutputStream out = Files.newOutputStream(zip); ZipOutputStream z = new ZipOutputStream(out)) {
			z.putNextEntry(new ZipEntry(top + "README.md"));
			z.write("read me".getBytes(StandardCharsets.UTF_8));
			z.closeEntry();
			if(file1 != null) {
				z.putNextEntry(new ZipEntry(entry1));
				z.write(Files.readAllBytes(file1));
				z.closeEntry();
			}
			if(file2 != null) {
				z.putNextEntry(new ZipEntry(entry2));
				z.write(Files.readAllBytes(file2));
				z.closeEntry();
			}
		}
		return zip;
	}

	private Catalog.Entry entry(String id, Path... files) throws IOException {

		List<Release.Asset> assets = new ArrayList<>();
		for(Path f : files)
			assets.add(new Release.Asset(f.getFileName().toString(), f.toUri().toString(), Http.sha256(f), Files.size(f)));
		Source source = new Source(Source.Type.URL, null, null, null, null, null, "1.0", assets);
		return new Catalog.Entry(id, id, null, null, source, "test");
	}

	/** A jar whose entry "content.txt" holds content; with plugins.config if requested. */
	private Path jar(String name, String content, boolean pluginsConfig) throws IOException {

		Path dir = Files.createDirectories(downloads.resolve(String.valueOf(System.nanoTime())));
		Path jar = dir.resolve(name);
		try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(out)) {
			zip.putNextEntry(new ZipEntry("content.txt"));
			zip.write(content.getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
			if(pluginsConfig) {
				zip.putNextEntry(new ZipEntry("plugins.config"));
				zip.write("Plugins, \"Other\", other.Other_Plugin\n".getBytes(StandardCharsets.UTF_8));
				zip.closeEntry();
			}
		}
		return jar;
	}

	private static String content(File jar) throws IOException {

		try (ZipFile zip = new ZipFile(jar)) {
			return new String(zip.getInputStream(zip.getEntry("content.txt")).readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	private File plugin(String rel) throws IOException {

		return home.pluginFile(rel);
	}

	private void assertNoStagingLeft() throws IOException {

		File staging = new File(home.stateDir(), "staging");
		String[] left = staging.list();
		assertTrue(left == null || left.length == 0, "staging folder not cleaned up");
	}
}
