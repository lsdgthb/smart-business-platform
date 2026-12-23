package com.smartbusiness.platform.iam.admin;

import java.util.UUID;

import com.smartbusiness.platform.common.idempotency.RequestHash;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class UserManagementControllerTest {

    @Test
    void samePasswordResetPayloadForDifferentUsersHasDifferentIdempotencyRequestHashes() {
        UserManagementService service = mock(UserManagementService.class);
        UserManagementController controller = new UserManagementController(service);
        UserManagementController.ResetPasswordRequest request =
                new UserManagementController.ResetPasswordRequest("replacement-password", "replacement-password", "3");

        controller.resetPassword(
                UUID.fromString("11111111-1111-1111-1111-111111111111"), "same-key", request);
        controller.resetPassword(
                UUID.fromString("22222222-2222-2222-2222-222222222222"), "same-key", request);

        ArgumentCaptor<RequestHash> hashes = ArgumentCaptor.forClass(RequestHash.class);
        verify(service, times(2)).resetPassword(any(), any(), any(), any(), any(), hashes.capture());
        assertNotEquals(hashes.getAllValues().get(0), hashes.getAllValues().get(1));
    }
}
