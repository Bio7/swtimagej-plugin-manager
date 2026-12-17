// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Set;

import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Table;
import org.eclipse.swt.widgets.TableColumn;
import org.eclipse.swt.widgets.TableItem;
import org.eclipse.swt.widgets.Text;

/**
 * Shows the sources offered by default (SWTImageJ, and whoever ships it), which can be turned off, and
 * edits the catalogs and repositories added by the user.
 */
final class SourcesDialog {

	private SourcesDialog() {
	}

	/** Returns true if something was saved. Call on the UI thread. */
	static boolean open(Shell parent, Home home, Defaults defaults, Set<String> disabled, String catalogs, String repositories, Icons icons) {

		Shell dialog = new Shell(parent, SWT.DIALOG_TRIM | SWT.APPLICATION_MODAL | SWT.RESIZE);
		dialog.setText("Plugin Sources");
		GridLayout layout = new GridLayout(1, false);
		layout.marginWidth = layout.marginHeight = 10;
		dialog.setLayout(layout);
		heading(dialog, "Offered by default");
		note(dialog, "Uncheck a source to hide its plugins." + (defaults.files.isEmpty() ? " Organizations that ship SWTImageJ can add their own in " + Defaults.FILE_NAME + "." : ""));
		Table table = new Table(dialog, SWT.BORDER | SWT.CHECK | SWT.FULL_SELECTION | SWT.V_SCROLL);
		table.setHeaderVisible(true);
		table.setLinesVisible(true);
		GridData td = new GridData(SWT.FILL, SWT.FILL, true, true);
		td.heightHint = 5 * table.getItemHeight() + table.getHeaderHeight();
		table.setLayoutData(td);
		column(table, "Source", 420);
		column(table, "Type", 80);
		column(table, "Offered by", 160);
		for(Defaults.Item item : defaults.items) {
			TableItem row = new TableItem(table, SWT.NONE);
			row.setText(new String[]{item.line(), item.catalog() ? "Catalog" : "Repository", item.from()});
			row.setImage(0, icons.get(item.catalog() ? "sources" : "link"));
			row.setChecked(!disabled.contains(item.line()));
			row.setData(item.line());
		}
		heading(dialog, "Your catalogs");
		note(dialog, "https URLs of JSON files that list plugins, one per line.");
		Text catalogText = area(dialog, catalogs, 3);
		heading(dialog, "Your repositories");
		note(dialog, "GitHub, GitLab or Gitea/Codeberg repository URLs (or plugin file links), one per line, optionally followed by a space and the\nfiles to install, e.g. \"https://github.com/owner/repo My_Plugin*.jar\".");
		Text repositoryText = area(dialog, repositories, 5);
		Composite buttons = new Composite(dialog, SWT.NONE);
		buttons.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		GridLayout bl = new GridLayout(3, false);
		bl.marginWidth = 0;
		buttons.setLayout(bl);
		new Label(buttons, SWT.NONE).setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		Button save = new Button(buttons, SWT.PUSH);
		save.setText("Save");
		Button cancel = new Button(buttons, SWT.PUSH);
		cancel.setText("Cancel");
		int width = Math.max(save.computeSize(SWT.DEFAULT, SWT.DEFAULT).x, cancel.computeSize(SWT.DEFAULT, SWT.DEFAULT).x) + 24;
		for(Button b : new Button[]{save, cancel}) {
			GridData gd = new GridData(SWT.FILL, SWT.CENTER, false, false);
			gd.widthHint = width;
			b.setLayoutData(gd);
		}
		dialog.setDefaultButton(save);
		boolean[] saved = {false};
		save.addListener(SWT.Selection, e -> {
			try {
				Set<String> off = new LinkedHashSet<>();
				for(TableItem row : table.getItems()) {
					if(!row.getChecked())
						off.add((String)row.getData());
				}
				// Keep what is turned off for sources that are not offered at the moment (another properties file)
				for(String line : disabled) {
					if(defaults.items.stream().noneMatch(i -> i.line().equals(line)))
						off.add(line);
				}
				Catalog.saveCatalogText(home, catalogText.getText());
				Catalog.saveRepositoryText(home, repositoryText.getText());
				Catalog.saveDisabled(home, off);
				saved[0] = true;
				dialog.close();
			} catch(IOException ex) {
				Dialogs.error(dialog, "Plugin Sources", ex.getMessage());
			}
		});
		cancel.addListener(SWT.Selection, e -> dialog.close());
		dialog.setSize(760, 600);
		AddDialog.center(parent, dialog);
		dialog.open();
		Display display = dialog.getDisplay();
		while(!dialog.isDisposed()) {
			if(!display.readAndDispatch())
				display.sleep();
		}
		return saved[0];
	}

	private static void heading(Composite parent, String text) {

		Label l = new Label(parent, SWT.NONE);
		l.setText(text);
		var fd = l.getFont().getFontData();
		for(var f : fd)
			f.setStyle(SWT.BOLD);
		var bold = new org.eclipse.swt.graphics.Font(l.getDisplay(), fd);
		l.setFont(bold);
		l.addDisposeListener(e -> bold.dispose());
		GridData gd = new GridData(SWT.FILL, SWT.CENTER, true, false);
		gd.verticalIndent = 6;
		l.setLayoutData(gd);
	}

	private static void note(Composite parent, String text) {

		Label l = new Label(parent, SWT.WRAP);
		l.setText(text);
		l.setForeground(parent.getDisplay().getSystemColor(SWT.COLOR_WIDGET_DARK_SHADOW));
		l.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
	}

	private static void column(Table table, String text, int width) {

		TableColumn c = new TableColumn(table, SWT.LEFT);
		c.setText(text);
		c.setWidth(width);
	}

	private static Text area(Composite parent, String text, int lines) {

		Text area = new Text(parent, SWT.BORDER | SWT.MULTI | SWT.V_SCROLL | SWT.H_SCROLL);
		area.setText(text);
		GridData gd = new GridData(SWT.FILL, SWT.FILL, true, true);
		gd.heightHint = lines * area.getLineHeight();
		area.setLayoutData(gd);
		return area;
	}
}
