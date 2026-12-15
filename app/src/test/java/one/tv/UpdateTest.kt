package one.tv

import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[30],application=android.app.Application::class)
class UpdateTest {
    @Test fun blockedAndCancelledDoNotReopenPermissions(){
        val context=org.robolectric.RuntimeEnvironment.getApplication()
        val receiver=InstallResult()
        for(status in listOf(android.content.pm.PackageInstaller.STATUS_FAILURE_BLOCKED,
            android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED)){
            receiver.onReceive(context,android.content.Intent(context.packageName+".INSTALL_RESULT")
                .putExtra("expectedSession",8)
                .putExtra(android.content.pm.PackageInstaller.EXTRA_SESSION_ID,8)
                .putExtra(android.content.pm.PackageInstaller.EXTRA_STATUS,status))
            assertNull(org.robolectric.Shadows.shadowOf(context).nextStartedActivity)
        }
    }
    @Test fun forwardsAndroidConfirmationOnce(){
        val context=org.robolectric.RuntimeEnvironment.getApplication()
        val result=android.content.Intent(context.packageName+".INSTALL_RESULT")
            .putExtra("expectedSession",8)
            .putExtra(android.content.pm.PackageInstaller.EXTRA_SESSION_ID,8)
            .putExtra(android.content.pm.PackageInstaller.EXTRA_STATUS,android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION)
            .putExtra(android.content.Intent.EXTRA_INTENT,android.content.Intent("test.confirm"))
        InstallResult().onReceive(context,result)
        val shadow=org.robolectric.Shadows.shadowOf(context)
        assertEquals("test.confirm",shadow.nextStartedActivity.action)
        assertNull(shadow.nextStartedActivity)
    }
    @Test fun acceptsOnlyVersionedOneTvDownloads() {
        val raw="""{"package":"one.tv","versionCode":1093,"versionName":"0.2.93","size":30000000,"sha256":"${"a".repeat(64)}","url":"https://github.com/Ayanabyte/ONE.tv/releases/download/v0.2.93/OneTV.apk"}"""
        assertEquals(1093L,TvUpdates.parse(raw).code)
        for(bad in listOf(raw.replace("github.com","example.org"),raw.replace("v0.2.93","latest"),
            raw.replace("one.tv","one.tv.preview"),raw.replace("30000000","0"),raw.replace("aaaa","xx"))){
            assertTrue(runCatching { TvUpdates.parse(bad) }.isFailure)
        }
    }
}
