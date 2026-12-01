package net.wp.client

import android.app.admin.DeviceAdminReceiver

/**
 * Device administrator used for one thing only: locking the phone's own screen
 * when the app locks itself. The policy is declared in res/xml/device_admin.xml
 * (force-lock), so nothing else can be done with this permission.
 */
class WpDeviceAdmin : DeviceAdminReceiver()
