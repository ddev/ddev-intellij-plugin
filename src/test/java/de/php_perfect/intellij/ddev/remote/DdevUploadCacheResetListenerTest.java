package de.php_perfect.intellij.ddev.remote;

import com.intellij.openapi.project.Project;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import de.php_perfect.intellij.ddev.cmd.Description;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

final class DdevUploadCacheResetListenerTest extends BasePlatformTestCase {
    @Override
    @BeforeEach
    protected void setUp() throws Exception {
        super.setUp();
    }

    @Override
    @AfterEach
    protected void tearDown() throws Exception {
        super.tearDown();
    }

    @Test
    void clearsCacheWhenProjectNotRunning() {
        final DdevContainerExecutor executor = Mockito.mock(DdevContainerExecutor.class);
        ServiceContainerUtil.replaceService(this.getProject(), DdevContainerExecutor.class, executor, this.getTestRootDisposable());

        final DdevUploadCacheResetListener listener = new DdevUploadCacheResetListener(this.getProject());

        listener.onDescriptionChanged(Description.builder().name("demo").status(Description.Status.RUNNING).build());
        Mockito.verify(executor, Mockito.never()).clearUploadCache();

        listener.onDescriptionChanged(Description.builder().name("demo").status(Description.Status.STOPPED).build());
        listener.onDescriptionChanged(null);
        Mockito.verify(executor, Mockito.times(2)).clearUploadCache();

        final Project disposed = Mockito.mock(Project.class);
        Mockito.when(disposed.isDisposed()).thenReturn(true);
        new DdevUploadCacheResetListener(disposed).onDescriptionChanged(null);
        Mockito.verify(disposed, Mockito.never()).getService(DdevContainerExecutor.class);
    }
}
