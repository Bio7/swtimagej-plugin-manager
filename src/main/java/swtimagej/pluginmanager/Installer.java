// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.ZipFile;

/**
 * Installs, updates and removes plugins as a whole: files are downloaded to a staging folder and checked
 * first, then moved into the plugins folder. If a file cannot be replaced or deleted because SWTImageJ has it
 * open (Windows locks the jars of loaded plugins), nothing is changed now and the whole change is scheduled
 * for the next start instead (see {@link Pending}).
 * <p>
 * Where files go, following the conventions of ImageJ: a jar with "_" in its name is a plugin and goes into
 * the plugins folder (or the subfolder the source names); a jar without "_" is a library and goes into
 * {@code plugins/jars}, unless it contains a {@code plugins.config}: then it is a plugin and an "_" is added
 * to its name, because ImageJ only adds jars with "_" to the menus.
 */
final class Installer {

	/** Talks to the user. Called from the worker thread. */
	interface Ui {

		void status(String text, double fraction);

		boolean confirm(String title, String message);
	}

	/** What changed. */
	record Result(boolean done, boolean restartRequired) {

		static final Result CANCELLED = new Result(false, false);
	}

	private static final String[] EXTENSIONS = {".jar", ".class", ".ijm", ".js", ".py", ".bsh", ".txt", ".zip"};
	private static final String ASIDE = ".pm-old";
	private final Home home;
	private final Registry registry;
	private final Ui ui;

	Installer(Home home, Registry registry, Ui ui) {
		this.home = home;
		this.registry = registry;
		this.ui = ui;
	}

	static boolean isInstallableName(String name) {

		if(name == null || name.isEmpty() || name.startsWith(".") || name.contains("/") || name.contains("\\") || name.contains(".."))
			return false;
		String lower = name.toLowerCase(Locale.ROOT);
		for(String ext : EXTENSIONS) {
			if(lower.endsWith(ext) && lower.length() > ext.length())
				return true;
		}
		return false;
	}

	/* ---------- install and update ---------- */

	private record Staged(Path file, String target, String sha256, boolean shared) {
	}

	Result install(Catalog.Entry entry, Release release) throws IOException {

		Registry.Installed previous = registry.get(entry.id());
		if(previous != null && previous.state != Registry.State.INSTALLED)
			throw new IOException(entry.name() + " has changes that are made at the next start of SWTImageJ. Restart SWTImageJ first.");
		if(!ui.confirm("Install " + entry.name(), installMessage(entry, release, previous)))
			return Result.CANCELLED;
		Path staging = newWorkDir("staging", entry.id());
		try {
			List<Staged> staged = download(entry, release, staging);
			List<File> replaced = new ArrayList<>();
			List<String> foreign = new ArrayList<>();
			for(Staged s : staged) {
				File target = home.pluginFile(s.target());
				if(s.shared())
					continue;
				if(target.exists()) {
					replaced.add(target);
					if(previous == null || !previous.owns(s.target()))
						foreign.add(s.target());
				}
			}
			if(!foreign.isEmpty() && !ui.confirm("Replace files", "These files are already in the plugins folder, but were not installed by the Plugin Manager:\n\n  " + shortList(foreign) + "\n\nReplace them?"))
				return Result.CANCELLED;
			List<File> obsolete = new ArrayList<>();
			if(previous != null) {
				for(Registry.InstalledFile f : previous.files) {
					boolean stillUsed = staged.stream().anyMatch(s -> s.target().equalsIgnoreCase(f.path()));
					if(!stillUsed && registry.otherOwners(f.path(), entry.id()).isEmpty()) {
						File old = home.pluginFile(f.path());
						if(old.exists())
							obsolete.add(old);
					}
				}
			}
			List<File> aside = new ArrayList<>(replaced);
			aside.addAll(obsolete);
			Transaction tx = new Transaction();
			boolean now = tx.moveAside(aside);
			if(now) {
				try {
					for(Staged s : staged) {
						if(!s.shared())
							tx.place(s.file(), home.pluginFile(s.target()));
					}
				} catch(IOException e) {
					tx.rollback();
					throw new IOException("Could not copy the files into the plugins folder: " + e.getMessage(), e);
				}
				schedule(tx.commit());
			} else {
				// Something is locked: make the whole change at the next start
				Path pendingDir = newWorkDir("pending", entry.id());
				Pending pending = Pending.load(home);
				for(File f : obsolete)
					pending.delete(f);
				int n = 0;
				for(Staged s : staged) {
					if(s.shared())
						continue;
					// numbered: a bundle may hold files of the same name in different folders
					Path moved = Files.createDirectories(pendingDir.resolve(String.valueOf(n++))).resolve(s.file().getFileName());
					Files.move(s.file(), moved, StandardCopyOption.REPLACE_EXISTING);
					pending.move(moved.toFile(), home.pluginFile(s.target()));
				}
				pending.save();
			}
			List<Registry.InstalledFile> files = new ArrayList<>();
			for(Staged s : staged)
				files.add(new Registry.InstalledFile(s.target(), s.sha256()));
			registry.put(new Registry.Installed(entry.id(), entry.name(), release.version(), entry.source(), files, Instant.now().toString(), now ? Registry.State.INSTALLED : Registry.State.PENDING_INSTALL));
			registry.save();
			return new Result(true, !now);
		} finally {
			deleteTree(staging); // in the pending case the files were moved out before
		}
	}

	private String installMessage(Catalog.Entry entry, Release release, Registry.Installed previous) {

		StringBuilder b = new StringBuilder();
		b.append(previous == null ? "Install " : "Update ").append(entry.name());
		if(previous != null && previous.version != null)
			b.append(" from version ").append(previous.version);
		if(release.version() != null)
			b.append(previous == null ? " version " : " to ").append(release.version());
		b.append("?\n\nSource: ").append(entry.source().describe()).append("\n\nFiles:\n");
		for(Release.Asset a : release.assets()) {
			b.append("  ").append(a.name());
			if(a.name().toLowerCase(Locale.ROOT).endsWith(".zip"))
				b.append("   (the files in its plugins folder)");
			String host = hostOf(a.url());
			if(host != null)
				b.append("   (from ").append(host).append(')');
			if(a.sha256() == null)
				b.append("   [no published checksum]");
			b.append('\n');
		}
		b.append("\nPlugins run with the same rights as SWTImageJ and can read and change your files. Install plugins only from sources you trust.");
		return b.toString();
	}

	private List<Staged> download(Catalog.Entry entry, Release release, Path staging) throws IOException {

		boolean defaults = entry.source().assets == null;
		List<Release.Asset> assets = release.assets();
		Path downloads = Files.createDirectories(staging.resolve("downloads"));
		// bundle files first: a plain release file that a bundle also holds (e.g. the plugin jar attached
		// next to the zip) is then left out
		List<Staged> fromBundles = new ArrayList<>();
		List<Staged> plain = new ArrayList<>();
		int bundles = 0;
		for(int i = 0; i < assets.size(); i++) {
			Release.Asset asset = assets.get(i);
			String name = asset.name();
			if(!isInstallableName(name))
				throw new IOException("Not an installable file name: " + name);
			Path file = downloads.resolve(name);
			int index = i;
			ui.status("Downloading " + name + " (" + (i + 1) + "/" + assets.size() + ")", (double)i / assets.size());
			String sha = Http.download(asset.url(), file, bytes -> {
				if(asset.size() > 0)
					ui.status("Downloading " + name + " (" + (bytes >> 10) + " of " + (asset.size() >> 10) + " KB)", (index + Math.min(1.0, (double)bytes / asset.size())) / assets.size());
			});
			if(asset.sha256() != null && !asset.sha256().equalsIgnoreCase(sha))
				throw new IOException("The checksum of " + name + " is wrong: the download is damaged or was changed. Nothing was installed.\nExpected " + asset.sha256() + "\nReceived " + sha);
			if(name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
				String root = Bundle.root(file);
				if(root != null) {
					ui.status("Unpacking " + name, (i + 1.0) / assets.size());
					for(Bundle.File f : Bundle.extract(file, root, staging.resolve("bundle-" + bundles++)))
						fromBundles.add(new Staged(f.extracted(), f.target(), Http.sha256(f.extracted()), false));
					Files.deleteIfExists(file);
					continue;
				}
				if(defaults) {
					Files.deleteIfExists(file); // e.g. examples or sources: no plugins folder, not installed
					continue;
				}
				// selected by a file pattern: installed as it is (ImageJ adds zips in plugins to the class path)
			}
			plain.add(new Staged(file, targetFor(name, file, entry.source().folder), sha, false));
		}
		List<Staged> staged = new ArrayList<>();
		Map<String, Staged> byTarget = new LinkedHashMap<>();
		for(Staged s : fromBundles)
			add(entry, s, staged, byTarget, false);
		for(Staged s : plain)
			add(entry, s, staged, byTarget, true);
		if(staged.isEmpty())
			throw new IOException("The release has no plugin files: its zip files have no plugins folder.");
		ui.status("Installing " + entry.name(), 1.0);
		return staged;
	}

	private void add(Catalog.Entry entry, Staged s, List<Staged> staged, Map<String, Staged> byTarget, boolean plain) throws IOException {

		String target = s.target();
		home.pluginFile(target); // throws for names outside the plugins folder
		Staged previous = byTarget.get(target.toLowerCase(Locale.ROOT));
		if(previous != null) {
			if(plain)
				return; // a bundle holds this file too: the bundle's copy is installed
			throw new IOException("Two files of the release would both be installed as " + target);
		}
		Map<String, String> owners = registry.otherOwners(target, entry.id());
		boolean shared = false;
		if(!owners.isEmpty()) {
			for(Map.Entry<String, String> owner : owners.entrySet()) {
				if(!s.sha256().equalsIgnoreCase(owner.getValue()))
					throw new IOException(target + " is already installed by \"" + owner.getKey() + "\" with different content. Remove that plugin first.");
			}
			shared = true; // the same library from another plugin: keep using it
		}
		Staged result = new Staged(s.file(), target, s.sha256(), shared);
		byTarget.put(target.toLowerCase(Locale.ROOT), result);
		staged.add(result);
	}

	private static String shortList(List<String> names) {

		if(names.size() <= 12)
			return String.join("\n  ", names);
		return String.join("\n  ", names.subList(0, 10)) + "\n  ... and " + (names.size() - 10) + " more";
	}

	/** Where a downloaded file goes, relative to the plugins folder. */
	static String targetFor(String name, Path file, String folder) {

		if(name.toLowerCase(Locale.ROOT).endsWith(".jar") && name.indexOf('_') < 0) {
			if(!hasPluginsConfig(file))
				return "jars/" + name; // a library
			name = name.substring(0, name.length() - 4) + "_.jar"; // a plugin: ImageJ needs "_" in the name
		}
		return folder == null ? name : folder + "/" + name;
	}

	static boolean hasPluginsConfig(Path jar) {

		try (ZipFile zip = new ZipFile(jar.toFile())) {
			return zip.getEntry("plugins.config") != null;
		} catch(IOException notAZip) {
			return false;
		}
	}

	/* ---------- uninstall ---------- */

	Result uninstall(Registry.Installed installed) throws IOException {

		if(installed.state == Registry.State.PENDING_REMOVAL)
			return new Result(false, true);
		if(installed.state == Registry.State.PENDING_INSTALL)
			throw new IOException(installed.name + " is installed at the next start of SWTImageJ. Restart SWTImageJ before removing it.");
		List<File> files = new ArrayList<>();
		List<String> kept = new ArrayList<>();
		for(Registry.InstalledFile f : installed.files) {
			if(!registry.otherOwners(f.path(), installed.id).isEmpty()) {
				kept.add(f.path());
				continue;
			}
			File file = home.pluginFile(f.path());
			if(file.exists())
				files.add(file);
		}
		StringBuilder message = new StringBuilder("Remove " + installed.name + (installed.version != null ? " " + installed.version : "") + "?\n\nThese files are deleted from the plugins folder:\n");
		for(File f : files)
			message.append("  ").append(home.relative(f)).append('\n');
		if(!kept.isEmpty())
			message.append("\nKept, because other plugins use them:\n  ").append(String.join("\n  ", kept)).append('\n');
		if(!ui.confirm("Remove " + installed.name, message.toString()))
			return Result.CANCELLED;
		Transaction tx = new Transaction();
		boolean now = tx.moveAside(files);
		if(now) {
			schedule(tx.commit());
			registry.remove(installed.id);
		} else {
			Pending pending = Pending.load(home);
			for(File f : files)
				pending.delete(f);
			pending.save();
			installed.state = Registry.State.PENDING_REMOVAL;
		}
		registry.save();
		return new Result(true, !now);
	}

	/* ---------- helpers ---------- */

	/** Files that could not be deleted now are deleted at the next start. */
	private void schedule(List<File> undeletable) throws IOException {

		if(undeletable.isEmpty())
			return;
		Pending pending = Pending.load(home);
		for(File f : undeletable)
			pending.delete(f);
		pending.save();
	}

	private Path newWorkDir(String kind, String id) throws IOException {

		String safe = id.replaceAll("[^A-Za-z0-9._-]", "_");
		Path dir = new File(home.stateDir(), kind).toPath().resolve(safe + "-" + System.currentTimeMillis());
		Files.createDirectories(dir);
		return dir;
	}

	static void deleteTree(Path dir) {

		if(dir == null || !Files.exists(dir))
			return;
		try (Stream<Path> paths = Files.walk(dir)) {
			paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
		} catch(IOException ignored) {
			// leftovers in plugin-manager/staging do no harm
		}
	}

	private static String hostOf(String url) {

		try {
			return URI.create(url).getHost();
		} catch(IllegalArgumentException e) {
			return null;
		}
	}

	/**
	 * Renames files to "*.pm-old" before they are replaced or deleted, so that everything can be undone. On
	 * Windows a rename fails if the file is open: that is how locked jars are found. ImageJ ignores
	 * "*.pm-old" files (they are no jars, classes or macros).
	 */
	private static final class Transaction {

		private final List<File[]> asides = new ArrayList<>();
		private final List<File> placed = new ArrayList<>();

		boolean moveAside(List<File> files) {

			for(File f : files) {
				if(!f.exists())
					continue;
				File aside = new File(f.getPath() + ASIDE);
				try {
					Files.deleteIfExists(aside.toPath());
					Files.move(f.toPath(), aside.toPath());
					asides.add(new File[]{f, aside});
				} catch(IOException locked) {
					restore();
					return false;
				}
			}
			return true;
		}

		void place(Path staged, File target) throws IOException {

			File parent = target.getParentFile();
			if(!parent.isDirectory() && !parent.mkdirs())
				throw new IOException("Cannot create " + parent);
			Files.move(staged, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
			placed.add(target);
		}

		void rollback() {

			for(File f : placed)
				f.delete();
			restore();
		}

		private void restore() {

			for(File[] pair : asides)
				pair[1].renameTo(pair[0]);
			asides.clear();
		}

		/** Deletes the renamed old files; returns those that could not be deleted. */
		List<File> commit() {

			List<File> failed = new ArrayList<>();
			for(File[] pair : asides) {
				if(!pair[1].delete())
					failed.add(pair[1]);
			}
			asides.clear();
			return failed;
		}
	}
}
