package com.travelassistant.location

import android.content.Context
import com.travelassistant.core.Manager
import com.travelassistant.core.RoutePlanner
import com.travelassistant.data.FallbackPlanner
import com.travelassistant.data.RoutingService
import java.io.File

/** The server first, then the engine on the phone once a road file is there. */
fun routePlanner(context: Context, online: RoutePlanner, directory: File, manager: Manager): RoutePlanner {
    val roads = File(directory, "roads.tar")
    val phone = lazy { RoutingService(PhoneRouteEngine(context, roads), manager, onPhone = true) }
    return FallbackPlanner(online) { if (roads.length() > 0) phone.value else null }
}
