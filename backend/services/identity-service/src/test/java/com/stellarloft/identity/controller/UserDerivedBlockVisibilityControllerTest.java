package com.stellarloft.identity.controller;

import com.stellarloft.common.storage.FileStorage;
import com.stellarloft.identity.service.BadgeService;
import com.stellarloft.identity.service.FollowService;
import com.stellarloft.identity.service.UserService;
import com.stellarloft.identity.service.UserUploadService;
import com.stellarloft.security.AuthPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class UserDerivedBlockVisibilityControllerTest {

    private static final long VIEWER = 7L;
    private static final long TARGET = 9L;

    private UserService userService;
    private FollowService followService;
    private BadgeService badgeService;
    private UserController userController;
    private FollowController followController;
    private ReputationController reputationController;
    private BadgeController badgeController;
    private final AuthPrincipal principal = new AuthPrincipal(VIEWER, "USER");

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        followService = mock(FollowService.class);
        badgeService = mock(BadgeService.class);
        userController = new UserController(userService, mock(FileStorage.class), mock(UserUploadService.class));
        followController = new FollowController(followService);
        reputationController = new ReputationController(userService);
        badgeController = new BadgeController(badgeService);
    }

    @Test
    void publicProfilePassesViewer() {
        userController.publicProfile(TARGET, principal);

        verify(userService).getPublicProfile(TARGET, VIEWER);
    }

    @Test
    void byUsernamePassesViewer() {
        userController.byUsername("alice", principal);

        verify(userService).findPublicBriefByUsername("alice", VIEWER);
    }

    @Test
    void followersAndFollowingPassViewer() {
        followController.followers(TARGET, 1, 10, principal);
        followController.following(TARGET, 2, 20, principal);

        verify(followService).pageFollowers(TARGET, 1, 10, VIEWER);
        verify(followService).pageFollowing(TARGET, 2, 20, VIEWER);
    }

    @Test
    void reputationPassesViewer() {
        reputationController.logs(TARGET, 1, 10, principal);

        verify(userService).pageReputationLogs(TARGET, 1, 10, VIEWER);
    }

    @Test
    void badgeWallPassesViewer() {
        badgeController.list(TARGET, principal);

        verify(badgeService).listWithOwnership(TARGET, VIEWER);
    }

    @Test
    void guestRequestsPassNullViewer() {
        userController.byUsername("alice", null);
        followController.followers(TARGET, 1, 10, null);
        reputationController.logs(TARGET, 1, 10, null);
        badgeController.list(TARGET, null);

        verify(userService).findPublicBriefByUsername("alice", null);
        verify(followService).pageFollowers(TARGET, 1, 10, null);
        verify(userService).pageReputationLogs(TARGET, 1, 10, null);
        verify(badgeService).listWithOwnership(TARGET, null);
    }
}
