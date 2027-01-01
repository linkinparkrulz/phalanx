package app.phalanx.messagingtest

import androidx.compose.runtime.Composable
import app.phalanx.designsystem.PhalanxTheme
import app.phalanx.phone.Actions
import app.phalanx.phone.Device
import app.phalanx.phone.Phone
import app.phalanx.phone.PhoneActivity
import app.phalanx.phone.Screen

class MainActivity : PhoneActivity() {
    @Composable
    override fun Content(phone: Phone, screen: Screen, device: Device) =
        PhalanxTheme(notice = NOTICE) { TestApp(screen, Actions(phone, device.share, device.saveBackup, device.openBackup)) }
}
