package de.php_perfect.intellij.ddev.actions;

import com.intellij.icons.AllIcons;
import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAwareAction;
import de.php_perfect.intellij.ddev.DdevIntegrationBundle;
import org.jetbrains.annotations.NotNull;

public final class UpgradeInstructionsAction extends DumbAwareAction {
    public UpgradeInstructionsAction() {
        super(
                DdevIntegrationBundle.messagePointer("action.DdevIntegration.UpgradeInstructions.text"),
                DdevIntegrationBundle.messagePointer("action.DdevIntegration.UpgradeInstructions.description"),
                AllIcons.Ide.External_link_arrow
        );
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent e) {
        BrowserUtil.browse("https://docs.ddev.com/en/stable/users/install/ddev-upgrade/");
    }
}
