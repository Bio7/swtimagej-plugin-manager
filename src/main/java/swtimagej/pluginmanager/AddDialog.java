// SPDX-License-Identifier: EPL-2.0
package swtimagej.pluginmanager;

import org.eclipse.swt.SWT;
import org.eclipse.swt.layout.GridData;
import org.eclipse.swt.layout.GridLayout;
import org.eclipse.swt.widgets.Button;
import org.eclipse.swt.widgets.Composite;
import org.eclipse.swt.widgets.Display;
import org.eclipse.swt.widgets.Label;
import org.eclipse.swt.widgets.Shell;
import org.eclipse.swt.widgets.Text;

/** Asks for a repository or file URL and, optionally, which release files to install. */
final class AddDialog {

	private AddDialog() {
	}

	/** Returns {url, file patterns} or null if cancelled. Call on the UI thread. */
	static String[] open(Shell parent) {

		Shell dialog = new Shell(parent, SWT.DIALOG_TRIM | SWT.APPLICATION_MODAL | SWT.RESIZE);
		dialog.setText("Add Plugin from URL");
		dialog.setLayout(new GridLayout(2, false));
		Label info = new Label(dialog, SWT.WRAP);
		info.setText("The URL of a repository whose releases contain the plugin, for example\n" //
				+ "  https://github.com/owner/repository\n" //
				+ "  https://gitlab.com/group/project (also self-hosted GitLab)\n" //
				+ "  https://codeberg.org/owner/repository (also Gitea and Forgejo)\n" //
				+ "or a direct https link to a plugin file (.jar, .ijm, .py, .js, .bsh).\n" //
				+ "The latest release is used; add /releases/tag/<tag> to the URL for a fixed one.");
		info.setLayoutData(new GridData(SWT.FILL, SWT.TOP, true, false, 2, 1));
		new Label(dialog, SWT.NONE).setText("URL:");
		Text url = new Text(dialog, SWT.BORDER);
		GridData ud = new GridData(SWT.FILL, SWT.CENTER, true, false);
		ud.widthHint = 420;
		url.setLayoutData(ud);
		new Label(dialog, SWT.NONE).setText("Files:");
		Text pattern = new Text(dialog, SWT.BORDER);
		pattern.setMessage("optional, e.g. My_Plugin*.jar (default: all .jar, .ijm, .py, .js, .bsh files)");
		pattern.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		Composite buttons = new Composite(dialog, SWT.NONE);
		buttons.setLayoutData(new GridData(SWT.RIGHT, SWT.CENTER, false, false, 2, 1));
		buttons.setLayout(new GridLayout(2, true));
		Button ok = new Button(buttons, SWT.PUSH);
		ok.setText("Add and Install...");
		ok.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		Button cancel = new Button(buttons, SWT.PUSH);
		cancel.setText("Cancel");
		cancel.setLayoutData(new GridData(SWT.FILL, SWT.CENTER, true, false));
		String[] result = new String[2];
		boolean[] accepted = {false};
		ok.setEnabled(false);
		url.addListener(SWT.Modify, e -> ok.setEnabled(!url.getText().isBlank()));
		ok.addListener(SWT.Selection, e -> {
			result[0] = url.getText().trim();
			result[1] = pattern.getText().trim();
			accepted[0] = true;
			dialog.close();
		});
		cancel.addListener(SWT.Selection, e -> dialog.close());
		dialog.setDefaultButton(ok);
		dialog.pack();
		center(parent, dialog);
		dialog.open();
		Display display = dialog.getDisplay();
		while(!dialog.isDisposed()) {
			if(!display.readAndDispatch())
				display.sleep();
		}
		return accepted[0] ? result : null;
	}

	static void center(Shell parent, Shell dialog) {

		var p = parent.getBounds();
		var d = dialog.getSize();
		dialog.setLocation(p.x + (p.width - d.x) / 2, p.y + (p.height - d.y) / 3);
	}
}
