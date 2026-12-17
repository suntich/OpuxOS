package io.github.lengsukq.opaldesk.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lengsukq.opaldesk.R
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes
import io.github.lengsukq.opaldesk.download.GitHubDownloadRoutes.Route

@Composable
internal fun WallpaperRoutePicker(
    routeId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    GitHubRoutePicker(
        selected = GitHubDownloadRoutes.wallpaperRoute(routeId),
        routes = GitHubDownloadRoutes.wallpaperRoutes,
        onSelect = { onSelect(it.id) },
        modifier = modifier,
    )
}

/** Show actual host names before opting into a third party. Never assume list order == saved ID. */
@Composable
internal fun GitHubRoutePicker(
    selected: Route,
    onSelect: (Route) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    routes: List<Route> = GitHubDownloadRoutes.updateRoutes,
) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = routes.indexOf(selected).coerceAtLeast(0))
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        OpalText(
            text = stringResource(R.string.github_routes_hint),
            fontSize = 11.sp,
            color = OpalPalette.TextSecondary,
        )
        LazyRow(
            state = list,
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(routes, key = { it.id }) { route ->
                val current = selected == route
                val accent = OpalPalette.AccentBlue
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .background(if (current) accent.copy(alpha = .15f) else OpalPalette.ChipFill)
                        .border(.8.dp, if (current) accent.copy(alpha = .28f) else OpalPalette.BorderHairline, CircleShape)
                        .selectable(current, enabled = enabled, role = Role.RadioButton) { if (!current) onSelect(route) }
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    OpalText(
                        text = when (route) {
                            Route.DIRECT -> stringResource(R.string.update_route_direct)
                            Route.PROXY_2 -> stringResource(R.string.github_routes_legacy, route.host)
                            else -> route.host
                        },
                        color = if (current) accent else OpalPalette.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
