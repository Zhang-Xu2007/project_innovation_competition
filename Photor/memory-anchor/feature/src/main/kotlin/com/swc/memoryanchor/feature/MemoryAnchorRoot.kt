package com.swc.memoryanchor.feature

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import com.swc.memoryanchor.contract.AnchorPhoto
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.swc.memoryanchor.contract.AnchorPackageType
import com.swc.memoryanchor.contract.MemoryAnchorPackage

// Photor Compose 宿主使用同一组路由键和按锚点区分的 ViewModel。
@Composable
fun MemoryAnchorRoot(
    graph: MemoryAnchorGraph,
    onCreateProject:(String,String,List<AnchorPhoto>)->Unit,
    onLegacy:()->Unit,
    mapSlot: MapRendererSlot = OfflineVectorTrailMapSlot,
    onExit: () -> Unit = {},
    onExport: (MemoryAnchorPackage) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val backStack=remember { mutableStateListOf<MaNavKey>(MaNavKey.Home) }
    val app=LocalContext.current.applicationContext as Application
    BackHandler { if(backStack.size>1) backStack.removeAt(backStack.lastIndex) else onExit() }
    Box(modifier.fillMaxSize()) {
        when(val key=backStack.last()) {
            MaNavKey.Home -> {
                val vm: HomeViewModel = viewModel(factory = viewModelFactory {
                    initializer { HomeViewModel(app, graph) }
                })
                HomeScreen(
                    onLegacy=onLegacy,
                    viewModel = vm,
                    onOpenAnchor = { anchorId, type ->
                        when (type) {
                            AnchorPackageType.THEME_CARD -> backStack.add(MaNavKey.Theme(anchorId))
                            AnchorPackageType.EVENT_RECAP -> backStack.add(MaNavKey.Event(anchorId))
                        }
                    },
                    onOpenPreferences = { backStack.add(MaNavKey.Preferences) }
                )
            }

            is MaNavKey.Theme -> {
                val vm: ThemeDetailViewModel = viewModel(key=key.toString(),factory = viewModelFactory {
                    initializer { ThemeDetailViewModel(app, graph, key.anchorId) }
                })
                ThemeDetailScreen(
                    onCreateProject=onCreateProject,
                    viewModel = vm,
                    onOpenPhotoDetail = { photoId, anchorId ->
                        backStack.add(MaNavKey.PhotoDetail(photoId, anchorId))
                    },
                    onBack = { if (backStack.size > 1) backStack.removeAt(backStack.size - 1) }
                )
            }

            is MaNavKey.Event -> {
                val vm: EventRecapViewModel = viewModel(key=key.toString(),factory = viewModelFactory {
                    initializer { EventRecapViewModel(app, graph, key.anchorId) }
                })
                EventRecapScreen(
                    onCreateProject=onCreateProject,
                    viewModel = vm,
                    mapSlot = mapSlot,
                    onOpenPhotoDetail = { photoId, anchorId ->
                        backStack.add(MaNavKey.PhotoDetail(photoId, anchorId))
                    },
                    onExport = onExport,
                    onBack = { if (backStack.size > 1) backStack.removeAt(backStack.size - 1) }
                )
            }

            is MaNavKey.PhotoDetail -> {
                val vm: PhotoDetailViewModel = viewModel(key=key.toString(),factory = viewModelFactory {
                    initializer { PhotoDetailViewModel(app, graph, key.photoId, key.anchorId) }
                })
                PhotoDetailScreen(
                    viewModel = vm,
                    onBack = { if (backStack.size > 1) backStack.removeAt(backStack.size - 1) }
                )
            }

            MaNavKey.Preferences -> {
                val vm: PrefsViewModel = viewModel(factory = viewModelFactory {
                    initializer { PrefsViewModel(graph) }
                })
                PrefsScreen(
                    viewModel = vm,
                    onBack = { if (backStack.size > 1) backStack.removeAt(backStack.size - 1) }
                )
            }
        }
    }
}
