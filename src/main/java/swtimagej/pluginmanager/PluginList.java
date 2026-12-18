// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.eclipse.swt.SWT;
import org.eclipse.swt.custom.ScrolledComposite;
import org.eclipse.swt.graphics.Color;
import org.eclipse.swt.graphics.Font;
import org.eclipse.swt.graphics.FontData;
import org.eclipse.swt.graphics.RGB;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.layout.RowLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Control;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Listener;
import org.eclipse.swt.widgets.Shell;

/**
 * The plugins as a list grouped by catalog: per row an icon colored by state, the name with version and
 * status, a description, and round action buttons (install, update, remove, details).
 */
final class PluginList {

	/** Widget data keys (also used by tests). */
	static final String ROW_KEY = "swtimagej.pluginmanager.row";
	static final String ACTION_KEY = "swtimagej.pluginmanager.action";

	interface Actions {

		void install(PluginRow row);

		void update(PluginRow row);

		void remove(PluginRow row);

		void selected(PluginRow row);
	}

	private final ScrolledComposite scroll;
	private final Composite content;
	private final Icons icons;
	private final Actions actions;
	private final Font bold;
	private Color background, alternate, selection, header, line, muted, green, orange;
	/* The background the colors were made for (see palette) */
	private RGB paletteBase;
	private Color foreground;
	private final Map<PluginRow, Composite> rowWidgets = new LinkedHashMap<>();
	private final List<Button> actionButtons = new ArrayList<>();
	private final Set<String> collapsed = new HashSet<>();
	private Map<String, List<PluginRow>> groups = new LinkedHashMap<>();
	private PluginRow selected;
	private boolean enabled = true;

	PluginList(Composite parent, Icons icons, Actions actions) {
		this.icons = icons;
		this.actions = actions;
		Display display = parent.getDisplay();
		palette(parent.getShell());
		FontData[] fd = parent.getFont().getFontData();
		for(FontData f : fd)
			f.setStyle(SWT.BOLD);
		bold = new Font(display, fd);
		scroll = new ScrolledComposite(parent, SWT.V_SCROLL | SWT.BORDER);
		scroll.setExpandHorizontal(true);
		scroll.setExpandVertical(true);
		scroll.getVerticalBar().setIncrement(24);
		content = new Composite(scroll, SWT.NONE);
		content.setBackground(background);
		content.setBackgroundMode(SWT.INHERIT_FORCE);
		GridLayout layout = new GridLayout(1, false);
		layout.marginWidth = layout.marginHeight = 0;
		layout.verticalSpacing = 0;
		content.setLayout(layout);
		scroll.setContent(content);
		scroll.addListener(SWT.Resize, e -> updateSize());
		scroll.addDisposeListener(e -> bold.dispose());
	}

	/**
	 * The colors of the list. Light: the colors of a list of the system. Dark: from the background of the window,
	 * which may be dark by a theme (e.g. the dark theme of an Eclipse application) while the system colors are
	 * those of a light list (white rows with the light text of the theme).
	 */
	private void palette(Shell shell) {

		Display display = shell.getDisplay();
		RGB window = shell.getBackground().getRGB();
		boolean dark = brightness(window) < 128;
		RGB bg = dark ? mix(window, new RGB(0, 0, 0), 0.25) : display.getSystemColor(SWT.COLOR_LIST_BACKGROUND).getRGB();
		if(bg.equals(paletteBase))
			return;
		paletteBase = bg;
		RGB fg = dark ? new RGB(0xE6, 0xE6, 0xE6) : display.getSystemColor(SWT.COLOR_LIST_FOREGROUND).getRGB();
		background = new Color(bg);
		alternate = new Color(mix(bg, fg, 0.03));
		header = new Color(mix(bg, fg, 0.07));
		line = new Color(mix(bg, fg, 0.14));
		muted = new Color(mix(bg, fg, 0.55));
		selection = new Color(mix(bg, display.getSystemColor(SWT.COLOR_LIST_SELECTION).getRGB(), dark ? 0.45 : 0.18));
		green = new Color(dark ? new RGB(0x6C, 0xC6, 0x7D) : new RGB(0x23, 0x80, 0x36));
		orange = new Color(dark ? new RGB(0xF0, 0xA8, 0x4B) : new RGB(0xB8, 0x62, 0x00));
		foreground = new Color(fg);
		if(content != null && !content.isDisposed())
			content.setBackground(background);
	}

	Control control() {

		return scroll;
	}

	/** Shows the rows (already filtered), grouped by {@link PluginRow#group} in the given order. */
	void show(List<PluginRow> rows, String emptyText) {

		groups = new LinkedHashMap<>();
		for(PluginRow row : rows)
			groups.computeIfAbsent(row.group, g -> new ArrayList<>()).add(row);
		rebuild(emptyText);
	}

	void setEnabled(boolean value) {

		enabled = value;
		for(Button b : actionButtons) {
			if(!b.isDisposed())
				b.setEnabled(value && !Boolean.FALSE.equals(b.getData("possible")));
		}
	}

	PluginRow selected() {

		return selected;
	}

	private void rebuild(String emptyText) {

		/* The window is styled now (a theme): the colors for its background */
		palette(content.getShell());
		String selectedId = selected != null ? selected.entry.id() : null;
		selected = null;
		content.setRedraw(false);
		for(Control c : content.getChildren())
			c.dispose();
		rowWidgets.clear();
		actionButtons.clear();
		if(groups.isEmpty()) {
			Label empty = new Label(content, SWT.CENTER | SWT.WRAP);
			empty.setText(emptyText);
			empty.setForeground(muted);
			GridData gd = new GridData(SWT.FILL, SWT.TOP, true, false);
			gd.verticalIndent = 40;
			empty.setLayoutData(gd);
		}
		for(Map.Entry<String, List<PluginRow>> group : groups.entrySet()) {
			heading(group.getKey(), group.getValue().size(), emptyText);
			if(collapsed.contains(group.getKey()))
				continue;
			int index = 0;
			for(PluginRow row : group.getValue()) {
				createRow(row, index++);
				if(row.entry.id().equals(selectedId))
					selected = row;
			}
		}
		paintSelection();
		content.setRedraw(true);
		updateSize();
		actions.selected(selected); // details of the (new data of the) selected row, or the overview
	}

	private void heading(String title, int count, String emptyText) {

		Composite h = new Composite(content, SWT.NONE);
		h.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		h.setBackground(header);
		GridLayout layout = new GridLayout(2, false);
		layout.marginWidth = 10;
		layout.marginHeight = 5;
		h.setLayout(layout);
		Label name = new Label(h, SWT.NONE);
		name.setForeground(foreground);
		name.setText((collapsed.contains(title) ? "▸  " : "▾  ") + title);
		name.setFont(bold);
		Label number = new Label(h, SWT.NONE);
		number.setText(count + (count == 1 ? " plugin" : " plugins"));
		number.setForeground(muted);
		number.setLayoutData(new GridData(SWT.END, SWT.CENTER, true, false));
		h.addPaintListener(e -> {
			e.gc.setForeground(line);
			e.gc.drawLine(0, h.getSize().y - 1, h.getSize().x, h.getSize().y - 1);
		});
		Listener toggle = e -> {
			if(!collapsed.remove(title))
				collapsed.add(title);
			rebuild(emptyText);
		};
		for(Control c : new Control[]{h, name, number}) {
			c.addListener(SWT.MouseUp, toggle);
			c.setCursor(h.getDisplay().getSystemCursor(SWT.CURSOR_HAND));
		}
		h.setToolTipText("Click to show or hide these plugins");
	}

	private void createRow(PluginRow row, int index) {

		Composite c = new Composite(content, SWT.NONE);
		c.setData(ROW_KEY, row.summary());
		c.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		c.setBackground(index % 2 == 0 ? background : alternate);
		c.setData("background", c.getBackground());
		GridLayout layout = new GridLayout(3, false);
		layout.marginWidth = 12;
		layout.marginHeight = 7;
		layout.horizontalSpacing = 12;
		c.setLayout(layout);
		c.addPaintListener(e -> {
			e.gc.setForeground(line);
			e.gc.drawLine(0, c.getSize().y - 1, c.getSize().x, c.getSize().y - 1);
		});
		Label icon = new Label(c, SWT.NONE);
		icon.setImage(icons.get(row.iconName()));
		icon.setLayoutData(new GridData(SWT.CENTER, SWT.CENTER, false, false));
		Composite text = new Composite(c, SWT.NONE);
		text.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		GridLayout tl = new GridLayout(1, false);
		tl.marginWidth = tl.marginHeight = 0;
		tl.verticalSpacing = 2;
		text.setLayout(tl);
		Composite title = new Composite(text, SWT.NONE);
		GridLayout ll = new GridLayout(3, false);
		ll.marginWidth = ll.marginHeight = 0;
		ll.horizontalSpacing = 8;
		title.setLayout(ll);
		Label name = new Label(title, SWT.NONE);
		name.setForeground(foreground);
		name.setText(row.name());
		name.setFont(bold);
		Label version = new Label(title, SWT.NONE);
		String v = row.installed != null ? row.installedVersion() : row.availableVersion();
		version.setText(v);
		version.setForeground(muted);
		Label status = new Label(title, SWT.NONE);
		status.setText(statusText(row));
		status.setForeground(row.canUpdate() || row.isPending() ? orange : row.installed != null ? green : muted);
		if(row.canUpdate() || row.isPending())
			status.setFont(bold);
		Label description = new Label(text, SWT.NONE);
		String d = row.entry.description() != null ? row.entry.description() : row.entry.source() != null ? row.entry.source().describe() : "";
		description.setText(firstSentence(d));
		description.setToolTipText(d.isEmpty() ? null : d);
		description.setForeground(muted);
		GridData dd = new GridData(SWT.FILL, SWT.CENTER, true, false);
		dd.widthHint = 120; // grows with the window, never forces it wider
		description.setLayoutData(dd);
		Composite buttons = new Composite(c, SWT.NONE);
		buttons.setLayoutData(new GridData(SWT.END, SWT.CENTER, false, false));
		RowLayout bl = new RowLayout(SWT.HORIZONTAL);
		bl.marginWidth = bl.marginHeight = 0;
		bl.marginLeft = bl.marginRight = bl.marginTop = bl.marginBottom = 0;
		bl.spacing = 4;
		bl.center = true;
		buttons.setLayout(bl);
		if(row.installed == null)
			action(buttons, row, "install", "Install " + row.name() + (row.release != null && row.release.version() != null ? " " + row.release.version() : ""), row.canInstall() && row.error == null, () -> actions.install(row));
		if(row.canUpdate())
			action(buttons, row, "update", "Update to " + row.availableVersion(), true, () -> actions.update(row));
		if(row.installed != null)
			action(buttons, row, "remove", "Remove " + row.name(), row.canRemove(), () -> actions.remove(row));
		action(buttons, row, "info", "Details", true, () -> select(row));
		Listener select = e -> select(row);
		for(Control part : new Control[]{c, icon, text, title, name, version, status, description, buttons})
			part.addListener(SWT.MouseDown, select);
		rowWidgets.put(row, c);
	}

	private void action(Composite parent, PluginRow row, String kind, String tooltip, boolean possible, Runnable run) {

		Button b = new Button(parent, SWT.PUSH | SWT.FLAT);
		if(icons.get(kind) != null)
			b.setImage(icons.get(kind));
		else // SWT without SVG support
			b.setText(Character.toUpperCase(kind.charAt(0)) + kind.substring(1));
		b.setToolTipText(tooltip);
		b.setData(ACTION_KEY, kind);
		b.setData("possible", possible);
		b.setEnabled(enabled && possible);
		b.addListener(SWT.Selection, e -> {
			select(row);
			run.run();
		});
		actionButtons.add(b);
	}

	private String statusText(PluginRow row) {

		if(row.installed != null) {
			if(row.installed.state == Registry.State.PENDING_INSTALL)
				return "restart SWTImageJ to finish";
			if(row.installed.state == Registry.State.PENDING_REMOVAL)
				return "removed at the next start";
			if(row.canUpdate())
				return "update available: " + row.availableVersion();
			return row.error != null ? "installed (cannot check for updates)" : "installed";
		}
		return row.error != null ? "not available" : "";
	}

	private static String firstSentence(String s) {

		int dot = s.indexOf(". ");
		return dot > 0 && dot < 140 ? s.substring(0, dot + 1) : s;
	}

	private void select(PluginRow row) {

		selected = row;
		paintSelection();
		actions.selected(row);
	}

	private void paintSelection() {

		for(Map.Entry<PluginRow, Composite> e : rowWidgets.entrySet()) {
			Composite c = e.getValue();
			c.setBackground(e.getKey() == selected ? selection : (Color)c.getData("background"));
		}
	}

	private void updateSize() {

		if(scroll.isDisposed())
			return;
		int width = scroll.getClientArea().width;
		scroll.setMinSize(content.computeSize(width, SWT.DEFAULT));
		content.layout(true, true);
	}

	private static RGB mix(RGB a, RGB b, double t) {

		return new RGB((int)Math.round(a.red + (b.red - a.red) * t), (int)Math.round(a.green + (b.green - a.green) * t), (int)Math.round(a.blue + (b.blue - a.blue) * t));
	}

	private static int brightness(RGB c) {

		return (c.red * 299 + c.green * 587 + c.blue * 114) / 1000;
	}
}
