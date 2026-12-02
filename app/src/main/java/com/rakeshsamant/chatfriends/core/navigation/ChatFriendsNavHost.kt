package com.rakeshsamant.chatfriends.core.navigation

import androidx.compose.foundation.layout.Arrangement
import com.rakeshsamant.chatfriends.R
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.rakeshsamant.chatfriends.feature.auth.AuthScreen
import com.rakeshsamant.chatfriends.feature.chat.ChatDetailScreen
import com.rakeshsamant.chatfriends.feature.chat.ChatsScreen
import com.rakeshsamant.chatfriends.feature.connections.ConnectionsScreen
import com.rakeshsamant.chatfriends.feature.discover.DiscoverScreen
import com.rakeshsamant.chatfriends.feature.onboarding.OnboardingScreen
import com.rakeshsamant.chatfriends.feature.profile.ProfileScreen
import com.rakeshsamant.chatfriends.feature.profile.ProfileViewScreen
import com.rakeshsamant.chatfriends.feature.randomchat.RandomChatScreen
import com.rakeshsamant.chatfriends.feature.safety.BlockedUsersScreen

/**
 * Root navigation. The session gate ([RootViewModel]) decides whether to drop the user on the
 * auth flow, onboarding, or the main tabbed app.
 */
@Composable
fun ChatFriendsNavHost(
    rootViewModel: RootViewModel = hiltViewModel(),
) {
    val state by rootViewModel.state.collectAsStateWithLifecycle()

    // Don't build the graph until the session resolves; otherwise a logged-in user briefly sees the
    // auth screen and navigation done during that window is discarded when the graph is rebuilt.
    val start = when (state) {
        RootState.LoggedOut -> Routes.AUTH
        RootState.NeedsOnboarding -> Routes.ONBOARDING
        RootState.Ready -> Routes.DISCOVER
        RootState.Loading, RootState.Error -> null
    }
    if (state == RootState.Error) {
        // We're signed in but couldn't confirm onboarding. Don't guess: ask the user to retry.
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.we_couldnt_load_your_account))
            Button(onClick = rootViewModel::retry) { Text(stringResource(R.string.retry)) }
        }
        return
    }
    if (start == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val nav = rememberNavController()
    NavHost(navController = nav, startDestination = start) {
        composable(Routes.AUTH) {
            AuthScreen(onAuthenticated = { needsOnboarding ->
                nav.navigate(if (needsOnboarding) Routes.ONBOARDING else Routes.DISCOVER) {
                    popUpTo(Routes.AUTH) { inclusive = true }
                }
            })
        }
        composable(Routes.ONBOARDING) {
            OnboardingScreen(onComplete = {
                nav.navigate(Routes.DISCOVER) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
            })
        }
        mainTabs(nav)
        composable(Routes.CHAT_DETAIL) { entry ->
            ChatDetailScreen(
                chatId = entry.arguments?.getString("chatId").orEmpty(),
                onBack = { nav.popBackStack() },
                onViewProfile = { userId -> nav.navigate(Routes.profileView(userId)) },
            )
        }
        composable(Routes.BLOCKED_USERS) {
            BlockedUsersScreen(onBack = { nav.popBackStack() })
        }
        composable(Routes.PROFILE_VIEW) { entry ->
            ProfileViewScreen(
                userId = entry.arguments?.getString("userId").orEmpty(),
                onBack = { nav.popBackStack() },
            )
        }
    }
}

private fun androidx.navigation.NavGraphBuilder.mainTabs(nav: NavHostController) {
    val tabRoutes = TopTab.entries.map { it.route }
    tabRoutes.forEach { route ->
        composable(route) {
            MainScaffold(nav = nav) { padding ->
                val openChat: (String) -> Unit = { nav.navigate(Routes.chatDetail(it)) }
                val viewProfile: (String) -> Unit = { nav.navigate(Routes.profileView(it)) }
                when (route) {
                    Routes.DISCOVER -> DiscoverScreen(modifier = Modifier.padding(padding), onOpenChat = openChat)
                    Routes.RANDOM -> RandomChatScreen(modifier = Modifier.padding(padding), onOpenChat = openChat)
                    Routes.CHATS -> ChatsScreen(modifier = Modifier.padding(padding), onOpenChat = openChat)
                    Routes.CONNECTIONS -> ConnectionsScreen(modifier = Modifier.padding(padding), onOpenChat = openChat, onViewProfile = viewProfile)
                    Routes.PROFILE -> ProfileScreen(
                        modifier = Modifier.padding(padding),
                        onOpenBlockedUsers = { nav.navigate(Routes.BLOCKED_USERS) },
                        onSignedOut = {
                            nav.navigate(Routes.AUTH) { popUpTo(0) { inclusive = true } }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun MainScaffold(
    nav: NavHostController,
    content: @Composable (androidx.compose.foundation.layout.PaddingValues) -> Unit,
) {
    val backStack by nav.currentBackStackEntryAsState()
    val current = backStack?.destination
    Scaffold(
        bottomBar = {
            NavigationBar {
                TopTab.entries.forEach { tab ->
                    val selected = current?.hierarchy?.any { it.route == tab.route } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = {
                            nav.navigate(tab.route) {
                                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(tab.icon, contentDescription = null) },
                        label = { Text(stringResource(tab.labelRes)) },
                    )
                }
            }
        },
    ) { padding -> content(padding) }
}
