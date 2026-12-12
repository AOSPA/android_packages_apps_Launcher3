/*
 * Copyright (C) 2008 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.launcher3.icons

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.PackageManager.NameNotFoundException
import android.content.res.Resources
import android.content.res.XmlResourceParser
import android.graphics.drawable.Drawable
import android.util.Log
import android.util.Xml
import java.io.IOException
import java.text.Collator
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/** Maps launcher activities to drawable resources supplied by an installed icon pack. */
class LauncherIconPack
private constructor(
    private val resources: Resources,
    private val componentIcons: Map<ComponentName, Int>,
) {
    private val applicationIcons = buildMap {
        componentIcons.forEach { (component, icon) -> putIfAbsent(component.packageName, icon) }
    }

    fun getIcon(component: ComponentName, density: Int): Drawable? =
        loadDrawable(componentIcons[component], density)

    fun getApplicationIcon(packageName: String, density: Int): Drawable? =
        loadDrawable(applicationIcons[packageName], density)

    private fun loadDrawable(id: Int?, density: Int): Drawable? {
        if (id == null) return null
        return try {
            resources.getDrawableForDensity(id, density, null)
        } catch (e: Resources.NotFoundException) {
            Log.w(TAG, "Could not load icon pack drawable $id", e)
            null
        }
    }

    data class InstalledPack(val packageName: String, val label: CharSequence)

    companion object {
        private const val TAG = "LauncherIconPack"
        private const val APP_FILTER = "appfilter"
        private const val ASSET_APP_FILTER = "$APP_FILTER.xml"

        private val PACK_ACTIONS =
            listOf(
                "org.adw.launcher.THEMES",
                "com.anddoes.launcher.THEME",
                "com.novalauncher.THEME",
                "com.teslacoilsw.launcher.THEME",
                "ch.deletescape.lawnchair.ICONPACK",
                "com.android.launcher3.THEME",
            )

        @JvmStatic
        fun getInstalledPacks(context: Context): List<InstalledPack> {
            val pm = context.packageManager
            val collator = Collator.getInstance(context.resources.configuration.locales[0])
            return PACK_ACTIONS.flatMap { action ->
                    pm.queryIntentActivities(Intent(action), 0) +
                        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(action), 0)
                }
                .distinctBy { it.activityInfo.packageName }
                .mapNotNull { result ->
                    val packageName = result.activityInfo.packageName
                    try {
                        val resources = pm.getResourcesForApplication(packageName)
                        val appFilterId = resources.getIdentifier(APP_FILTER, "xml", packageName)
                        if (
                            appFilterId == 0 &&
                                ASSET_APP_FILTER !in resources.assets.list("").orEmpty()
                        ) {
                            return@mapNotNull null
                        }
                        InstalledPack(
                            packageName,
                            result.activityInfo.applicationInfo.loadLabel(pm),
                        )
                    } catch (_: NameNotFoundException) {
                        null
                    } catch (e: IOException) {
                        Log.w(TAG, "Could not inspect icon pack $packageName", e)
                        null
                    }
                }
                .sortedWith { a, b -> collator.compare(a.label.toString(), b.label.toString()) }
        }

        @JvmStatic
        fun getVersion(pm: PackageManager, packageName: String): String? {
            if (packageName.isEmpty()) return null
            return try {
                val info = pm.getPackageInfo(packageName, 0)
                val app = info.applicationInfo ?: return null
                if (!app.enabled) return null
                "$packageName:${info.longVersionCode}:${info.lastUpdateTime}:${app.sourceDir}"
            } catch (_: NameNotFoundException) {
                null
            }
        }

        @JvmStatic
        fun load(pm: PackageManager, packageName: String): LauncherIconPack? {
            return try {
                val resources = pm.getResourcesForApplication(packageName)
                val appFilterId = resources.getIdentifier(APP_FILTER, "xml", packageName)
                val icons =
                    if (appFilterId != 0) {
                        resources.getXml(appFilterId).use { readIcons(it, resources, packageName) }
                    } else {
                        resources.assets.open(ASSET_APP_FILTER).use { input ->
                            val parser = Xml.newPullParser()
                            parser.setInput(input, null)
                            readIcons(parser, resources, packageName)
                        }
                    }
                if (icons.isEmpty()) null else LauncherIconPack(resources, icons)
            } catch (_: NameNotFoundException) {
                null
            } catch (e: IOException) {
                Log.w(TAG, "Could not read icon pack $packageName", e)
                null
            } catch (e: XmlPullParserException) {
                Log.w(TAG, "Could not parse icon pack $packageName", e)
                null
            } catch (e: Resources.NotFoundException) {
                Log.w(TAG, "Could not load resources for icon pack $packageName", e)
                null
            }
        }

        private fun readIcons(
            parser: XmlPullParser,
            resources: Resources,
            packageName: String,
        ): Map<ComponentName, Int> = buildMap {
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType != XmlPullParser.START_TAG || parser.name != "item") continue
                val componentName = parser.getAttributeValue(null, "component") ?: continue
                val component =
                    ComponentName.unflattenFromString(
                        componentName.removePrefix("ComponentInfo{").removeSuffix("}")
                    ) ?: continue
                val resId =
                    (parser as? XmlResourceParser)?.getAttributeResourceValue(null, "drawable", 0)
                val iconId =
                    if (resId != null && resId != 0) {
                        resId
                    } else {
                        val name =
                            parser.getAttributeValue(null, "drawable")?.removePrefix("@")
                                ?: continue
                        resources.getIdentifier(name, "drawable", packageName).takeIf { it != 0 }
                            ?: resources.getIdentifier(name, "mipmap", packageName)
                    }
                if (iconId != 0) put(component, iconId)
            }
        }
    }
}
