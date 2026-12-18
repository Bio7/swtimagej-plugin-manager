// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.io.File;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.SashForm;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.program.Program;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Combo;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.ProgressBar;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

import ij.Menus;
import ij.WindowManager;
import ij.gui.GUI;
import ij.plugin.frame.PlugInFrame;

/**
 * Plugins &gt; Plugin Manager...: installs, updates and removes SWTImageJ plugins published as releases on
 * GitHub, GitLab or Gitea/Forgejo, or listed in a catalog.
 */
public class Plugin_Manager extends PlugInFrame implements PluginList.Actions {

	static final String SELF_ID = "plugin-manager";
	private static final String SELF_REPO = "Bio7/swtimagej-plugin-manager";
	/* Display data is shared by all class loaders: after "Refresh Menus" this class is loaded again. */
	private static final String OPEN_SHELL_KEY = "swtimagej.pluginmanager.shell";
	private static final String[] FILTERS = {"All plugins", "Installed", "Updates available", "Not installed"};
	private static final String ADDED_BY_YOU = "Added by you";
	private static final String NOT_LISTED = "Installed, no longer listed";
	private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Plugin Manager");
		t.setDaemon(true);
		return t;
	});
	private Home home;
	private Icons icons;
	private PluginList list;
	private Text details;
	private Label statusLabel;
	private ProgressBar progress;
	private Combo filter;
	private Text search;
	private Button updateAllButton, refreshButton, addButton, sourcesButton;
	private List<PluginRow> rows = List.of();
	private List<String> problems = List.of();
	private Defaults defaults = Defaults.builtIn();
	private boolean busy;
	private boolean loaded;
	private boolean duplicate;
	private boolean firstRefresh = true;

	public Plugin_Manager() {
		super("Plugin Manager");
		Display.getDefault().syncExec(this::open);
		if(!duplicate) {
			WindowManager.addWindow(this);
			Display.getDefault().asyncExec(() -> runTask("Plugin Manager", () -> doRefresh(false))); // widgets only on the UI thread
		}
	}

	/* ---------- window ---------- */

	private void open() {

		Display display = shell.getDisplay();
		if(display.getData(OPEN_SHELL_KEY) instanceof Shell other && !other.isDisposed()) {
			duplicate = true;
			shell.dispose();
			worker.shutdown();
			other.setMinimized(false);
			other.forceActive();
			return;
		}
		try {
			home = Home.ofImageJ();
		} catch(IllegalStateException e) {
			duplicate = true;
			shell.dispose();
			worker.shutdown();
			ij.IJ.error("Plugin Manager", e.getMessage());
			return;
		}
		try {
			ApiCache.use(new File(home.stateDir(), "api-cache.json"));
		} catch(IOException e) {
			// works without the cache, only with more requests
		}
		display.setData(OPEN_SHELL_KEY, shell);
		icons = new Icons(display);
		shell.addDisposeListener(e -> {
			worker.shutdownNow();
			icons.dispose();
			if(display.getData(OPEN_SHELL_KEY) == shell)
				display.setData(OPEN_SHELL_KEY, null);
		});
		/* Not on macOS: there the icon of a window is the icon of the application in the Dock (like PlugInFrame) */
		if(icons.get("plugin") != null && !ij.IJ.isMacOSX())
			shell.setImage(icons.get("plugin"));
		GridLayout layout = new GridLayout(1, false);
		layout.marginWidth = layout.marginHeight = 10;
		layout.verticalSpacing = 8;
		shell.setLayout(layout);
		// search and filter
		Composite top = new Composite(shell, SWT.NONE);
		top.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		GridLayout tl = new GridLayout(4, false);
		tl.marginWidth = tl.marginHeight = 0;
		top.setLayout(tl);
		search = new Text(top, SWT.SEARCH | SWT.ICON_SEARCH | SWT.ICON_CANCEL);
		search.setMessage("Search plugins");
		search.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		search.addListener(SWT.Modify, e -> fillList());
		new Label(top, SWT.NONE).setText("  Show:");
		filter = new Combo(top, SWT.READ_ONLY);
		filter.setItems(FILTERS);
		filter.select(0);
		filter.addListener(SWT.Selection, e -> fillList());
		refreshButton = button(top, "Refresh", "refresh", "Read the catalogs again and check for updates", this::refresh);
		// list and details
		SashForm sash = new SashForm(shell, SWT.VERTICAL);
		sash.setLayoutData(new GridData(SWT.FILL, SWT.FILL, true, true));
		list = new PluginList(sash, icons, this);
		details = new Text(sash, SWT.BORDER | SWT.MULTI | SWT.READ_ONLY | SWT.WRAP | SWT.V_SCROLL);
		sash.setWeights(70, 30);
		// status
		Composite status = new Composite(shell, SWT.NONE);
		status.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		GridLayout sl = new GridLayout(2, false);
		sl.marginWidth = sl.marginHeight = 0;
		status.setLayout(sl);
		statusLabel = new Label(status, SWT.NONE);
		statusLabel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		progress = new ProgressBar(status, SWT.SMOOTH);
		GridData pd = new GridData(SWT.RIGHT, SWT.CENTER, false, false);
		pd.widthHint = 160;
		progress.setLayoutData(pd);
		progress.setMaximum(1000);
		progress.setVisible(false);
		new Label(shell, SWT.SEPARATOR | SWT.HORIZONTAL).setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		// buttons, all of the same width
		Composite bottom = new Composite(shell, SWT.NONE);
		bottom.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		GridLayout bl = new GridLayout(6, false);
		bl.marginWidth = bl.marginHeight = 0;
		bottom.setLayout(bl);
		updateAllButton = button(bottom, "Update All", "update", "Install all available updates", this::updateAll);
		addButton = button(bottom, "Add from URL...", "link", "Install a plugin from a GitHub, GitLab or Gitea/Codeberg repository, or from a link to a plugin file", this::addFromUrl);
		sourcesButton = button(bottom, "Sources...", "sources", "The catalogs and repositories the plugins come from", this::editSources);
		Button folder = button(bottom, "Plugins Folder", "folder", "Open the plugins folder", () -> Program.launch(home.plugins.getPath()));
		new Label(bottom, SWT.NONE).setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		Button close = button(bottom, "Close", null, null, () -> shell.close());
		equalWidth(updateAllButton, addButton, sourcesButton, folder, close);
		shell.setSize(900, 640);
		GUI.center(shell);
		fillList();
		shell.open();
		updateButtons();
	}

	@Override
	public void close() {

		super.close();
		worker.shutdownNow();
	}

	private Button button(Composite parent, String text, String icon, String tooltip, Runnable action) {

		Button b = new Button(parent, SWT.PUSH);
		b.setText(text);
		if(icon != null && icons.get(icon) != null)
			b.setImage(icons.get(icon));
		if(tooltip != null)
			b.setToolTipText(tooltip);
		b.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, false, false));
		b.addListener(SWT.Selection, e -> action.run());
		return b;
	}

	private static void equalWidth(Button... buttons) {

		int width = 0;
		for(Button b : buttons)
			width = Math.max(width, b.computeSize(SWT.DEFAULT, SWT.DEFAULT).x);
		for(Button b : buttons)
			((GridData)b.getLayoutData()).widthHint = width + 8;
	}

	private void fillList() {

		if(list == null || list.control().isDisposed())
			return;
		String query = search.getText().trim().toLowerCase(Locale.ROOT);
		int mode = filter.getSelectionIndex();
		List<PluginRow> shown = new ArrayList<>();
		for(PluginRow row : rows) {
			boolean show = switch(mode) {
				case 1 -> row.installed != null;
				case 2 -> row.canUpdate();
				case 3 -> row.installed == null;
				default -> true;
			};
			if(show && row.matches(query))
				shown.add(row);
		}
		String empty = !loaded ? "Reading the plugin catalogs..." : rows.isEmpty() ? "No plugins found. Check the catalogs in \"Sources...\", or use \"Add from URL...\"." : "No plugins match.";
		list.show(shown, empty);
		updateButtons();
	}

	@Override
	public void selected(PluginRow row) {

		if(details != null && !details.isDisposed())
			details.setText(row != null ? describe(row) : overview());
	}

	@Override
	public void install(PluginRow row) {

		install(List.of(row));
	}

	@Override
	public void update(PluginRow row) {

		install(List.of(row));
	}

	@Override
	public void remove(PluginRow row) {

		removeRows(List.of(row));
	}

	private void updateButtons() {

		if(updateAllButton == null || updateAllButton.isDisposed())
			return;
		updateAllButton.setEnabled(!busy && rows.stream().anyMatch(PluginRow::canUpdate));
		refreshButton.setEnabled(!busy);
		addButton.setEnabled(!busy);
		sourcesButton.setEnabled(!busy);
		list.setEnabled(!busy);
	}

	private String overview() {

		StringBuilder b = new StringBuilder();
		b.append("Select a plugin to see its details.\n\n");
		b.append("Plugins folder: ").append(home.plugins).append('\n');
		b.append("Plugins are installed from the releases of their GitHub, GitLab or Gitea/Codeberg repositories. Use \"Add from URL...\" for a repository that is not listed, and \"Sources...\" to add catalogs.\n");
		if(!defaults.files.isEmpty())
			b.append("Default sources from: ").append(String.join(", ", defaults.files)).append('\n');
		if(!problems.isEmpty()) {
			b.append("\nProblems:\n");
			for(String p : problems)
				b.append("  - ").append(p).append('\n');
		}
		return b.toString();
	}

	private String describe(PluginRow row) {

		StringBuilder b = new StringBuilder();
		Catalog.Entry e = row.entry;
		b.append(e.name()).append('\n');
		if(e.description() != null)
			b.append(e.description()).append('\n');
		b.append("\nStatus: ").append(row.status()).append('\n');
		if(row.installed != null) {
			b.append("Installed: ").append(row.installed.version != null ? row.installed.version : "unknown version");
			if(row.installed.installedAt != null)
				b.append(" (").append(row.installed.installedAt, 0, Math.min(10, row.installed.installedAt.length())).append(')');
			b.append("\n  Files: ");
			List<String> paths = row.installed.files.stream().map(Registry.InstalledFile::path).toList();
			List<String> libraries = paths.stream().filter(p -> p.startsWith("jars/")).toList();
			if(libraries.size() > 5) { // a bundle: the plugin files, and the libraries only counted
				List<String> shown = new ArrayList<>(paths.stream().filter(p -> !p.startsWith("jars/")).toList());
				shown.add(libraries.size() + " libraries in jars/");
				b.append(String.join(", ", shown)).append('\n');
			} else {
				b.append(String.join(", ", paths)).append('\n');
			}
		}
		if(row.release != null) {
			b.append("Latest release: ").append(row.release.tag() != null ? row.release.tag() : "-").append('\n');
			b.append("  Files: ").append(String.join(", ", row.release.assets().stream().map(Release.Asset::name).toList())).append('\n');
			if(row.release.page() != null)
				b.append("  Release notes: ").append(row.release.page()).append('\n');
		}
		if(e.source() != null)
			b.append("Source: ").append(e.source().describe()).append('\n');
		if(e.homepage() != null)
			b.append("Homepage: ").append(e.homepage()).append('\n');
		b.append("Listed by: ").append(e.addedByUser() ? "you (Add from URL / Sources)" : e.origin().contains("://") ? e.origin() : e.origin() + " (default repository)").append('\n');
		if(row.error != null)
			b.append("\nProblem: ").append(row.error).append('\n');
		return b.toString();
	}

	/* ---------- background work ---------- */

	private interface Task {

		void run() throws Exception;
	}

	private void runTask(String title, Task task) {

		if(busy || shell.isDisposed())
			return;
		setBusy(true);
		worker.submit(() -> {
			try {
				task.run();
			} catch(Throwable t) {
				if(!Thread.currentThread().isInterrupted())
					showError(title, t.getMessage() != null ? t.getMessage() : t.toString());
			} finally {
				ui(() -> setBusy(false));
			}
		});
	}

	private void setBusy(boolean value) {

		busy = value;
		if(!value) {
			progress.setVisible(false);
			shell.setCursor(null);
		} else {
			shell.setCursor(shell.getDisplay().getSystemCursor(SWT.CURSOR_APPSTARTING));
		}
		updateButtons();
	}

	/** Runs on the UI thread, if the window is still open. */
	private void ui(Runnable r) {

		Display display = Display.getDefault();
		if(display.isDisposed())
			return;
		display.asyncExec(() -> {
			if(!shell.isDisposed())
				r.run();
		});
	}

	private final Installer.Ui bridge = new Installer.Ui() {

		@Override
		public void status(String text, double fraction) {

			ui(() -> {
				statusLabel.setText(text);
				progress.setVisible(true);
				progress.setSelection((int)Math.round(Math.max(0, Math.min(1, fraction)) * 1000));
			});
		}

		@Override
		public boolean confirm(String title, String message) {

			AtomicBoolean answer = new AtomicBoolean(false);
			Display.getDefault().syncExec(() -> {
				if(!shell.isDisposed())
					answer.set(Dialogs.ask(shell, title, message));
			});
			return answer.get();
		}
	};

	private void showError(String title, String message) {

		ui(() -> Dialogs.error(shell, title, message));
	}

	private void showInfo(String title, String message) {

		ui(() -> Dialogs.info(shell, title, message));
	}

	/* ---------- actions ---------- */

	/** The Refresh button: asks the servers again, also for answers that are cached. */
	private void refresh() {

		runTask("Plugin Manager", () -> doRefresh(true));
	}

	private void doRefresh(boolean revalidate) throws IOException {

		if(firstRefresh) {
			firstRefresh = false;
			// For SWTImageJ versions that do not apply plugins.pending at their start
			Pending pending = Pending.load(home);
			if(!pending.isEmpty() && pending.apply() > 0)
				Menus.updateImageJMenus();
		}
		Registry registry = Registry.load(home);
		if(registry.reconcile(home, Pending.load(home)) | registerSelf(registry))
			registry.save();
		bridge.status("Reading the catalogs...", 0);
		Defaults found = Defaults.load(home);
		List<String> errors = new ArrayList<>(found.problems);
		Map<String, String> catalogNames = new LinkedHashMap<>();
		List<Catalog.Entry> entries = Catalog.load(home, found, errors, catalogNames);
		List<String> groupOrder = new ArrayList<>(catalogNames.values());
		groupOrder.add(ADDED_BY_YOU);
		groupOrder.add(NOT_LISTED);
		Map<String, PluginRow> byId = new LinkedHashMap<>();
		for(Catalog.Entry e : entries) {
			String group = e.addedByUser() ? ADDED_BY_YOU : catalogNames.getOrDefault(e.origin(), e.origin());
			byId.put(e.id(), new PluginRow(e, registry.get(e.id()), group));
		}
		for(Registry.Installed i : registry.all()) {
			if(!byId.containsKey(i.id)) // installed, but no longer listed
				byId.put(i.id, new PluginRow(new Catalog.Entry(i.id, i.name != null ? i.name : i.id, null, i.source != null ? i.source.webUrl() : null, i.source, "(no longer listed)"), i, NOT_LISTED));
		}
		List<PluginRow> all = new ArrayList<>(byId.values());
		all.sort(Comparator.<PluginRow> comparingInt(r -> groupOrder.indexOf(r.group)).thenComparing(r -> r.name().toLowerCase(Locale.ROOT)));
		for(int i = 0; i < all.size(); i++) {
			PluginRow row = all.get(i);
			bridge.status("Checking " + row.name() + "...", (double)i / all.size());
			if(row.entry.source() == null) {
				row.error = "The source of this plugin is unknown.";
				continue;
			}
			try {
				row.release = ReleaseResolver.resolve(row.entry.source(), revalidate);
			} catch(IOException e) {
				row.error = e.getMessage();
			}
		}
		long updates = all.stream().filter(PluginRow::canUpdate).count();
		String summary = all.size() + " plugins, " + all.stream().filter(r -> r.installed != null).count() + " installed" + (updates > 0 ? ", " + updates + " update" + (updates > 1 ? "s" : "") + " available" : "") + (errors.isEmpty() ? "" : "  -  " + errors.size() + " problem(s), see the details below");
		ui(() -> {
			rows = all;
			problems = errors;
			defaults = found;
			loaded = true;
			fillList();
			statusLabel.setText(summary);
		});
	}

	private void updateAll() {

		install(rows.stream().filter(PluginRow::canUpdate).toList());
	}

	private void install(List<PluginRow> selection) {

		if(selection.isEmpty())
			return;
		runTask("Install", () -> {
			Registry registry = Registry.load(home);
			Installer installer = new Installer(home, registry, bridge);
			boolean menus = false, restart = false;
			for(PluginRow row : selection) {
				Release release = row.release != null ? row.release : ReleaseResolver.resolve(row.entry.source());
				Installer.Result result = installer.install(row.entry, release);
				menus |= result.done() && !result.restartRequired();
				restart |= result.restartRequired();
			}
			finish(menus, restart);
		});
	}

	private void removeRows(List<PluginRow> selection) {

		if(selection.isEmpty())
			return;
		runTask("Remove", () -> {
			Registry registry = Registry.load(home);
			Installer installer = new Installer(home, registry, bridge);
			boolean menus = false, restart = false;
			for(PluginRow row : selection) {
				Registry.Installed installed = registry.get(row.entry.id());
				if(installed == null)
					continue;
				Installer.Result result = installer.uninstall(installed);
				menus |= result.done() && !result.restartRequired();
				restart |= result.restartRequired();
			}
			finish(menus, restart);
		});
	}

	private void finish(boolean menus, boolean restart) throws IOException {

		if(menus) {
			bridge.status("Updating the menus...", 1);
			Menus.updateImageJMenus();
		}
		doRefresh(false);
		if(restart)
			showInfo("Restart SWTImageJ", "Some plugin files are in use. The changes are made when SWTImageJ is started the next time.");
	}

	private void addFromUrl() {

		String[] input = AddDialog.open(shell);
		if(input == null)
			return;
		List<PluginRow> current = rows;
		runTask("Add from URL", () -> {
			Catalog.Entry typed = Catalog.fromRepositoryLine(input[0] + (input[1].isBlank() ? "" : " " + input[1]));
			bridge.status("Looking for the " + (typed.source().tag != null ? "release " + typed.source().tag : "latest release") + " of " + typed.source().describe() + "...", 0);
			// The release the user asked for (a fixed tag or file pattern is kept) ...
			Release release = ReleaseResolver.resolve(typed.source());
			// ... installed as the listed plugin if a catalog offers this repository, so updates are found
			Catalog.Entry entry = typed;
			for(PluginRow row : current) {
				if(row.entry.source() != null && row.entry.source().key().equals(typed.source().key()))
					entry = row.entry;
			}
			if(entry.addedByUser())
				entry = Catalog.addRepository(home, input[0], input[1]);
			Registry registry = Registry.load(home);
			Registry.Installed installed = registry.get(entry.id());
			if(installed != null && !Versions.isNewer(release.version(), installed.version)) {
				doRefresh(false);
				showInfo("Add from URL", entry.name() + " " + (installed.version != null ? installed.version + " " : "") + "is already installed.");
				return;
			}
			Installer.Result result = new Installer(home, registry, bridge).install(entry, release);
			finish(result.done() && !result.restartRequired(), result.restartRequired());
		});
	}

	private void editSources() {

		String catalogs, repositories;
		java.util.Set<String> disabled;
		try {
			catalogs = Catalog.catalogText(home);
			repositories = Catalog.repositoryText(home);
			disabled = Catalog.disabled(home);
		} catch(IOException e) {
			showError("Sources", e.getMessage());
			return;
		}
		if(SourcesDialog.open(shell, home, Defaults.load(home), disabled, catalogs, repositories, icons))
			refresh();
	}

	/**
	 * The manager itself is usually installed by hand (drag and drop, Plugins &gt; Install...), so it is
	 * registered the first time it runs, to be updated like any other plugin.
	 */
	private boolean registerSelf(Registry registry) {

		if(registry.get(SELF_ID) != null)
			return false;
		try {
			File jar = new File(Plugin_Manager.class.getProtectionDomain().getCodeSource().getLocation().toURI());
			String rel = jar.isFile() ? home.relative(jar) : null;
			if(rel == null)
				return false;
			Source source = new Source(Source.Type.GITHUB, "github.com", SELF_REPO, null, "Plugin_Manager*.jar", null, null, null);
			String version = Plugin_Manager.class.getPackage().getImplementationVersion();
			registry.put(new Registry.Installed(SELF_ID, "Plugin Manager", version, source, List.of(new Registry.InstalledFile(rel, Http.sha256(jar.toPath()))), Instant.now().toString(), Registry.State.INSTALLED));
			return true;
		} catch(Exception e) {
			return false; // not run from a jar in the plugins folder (e.g. from an IDE)
		}
	}
}
