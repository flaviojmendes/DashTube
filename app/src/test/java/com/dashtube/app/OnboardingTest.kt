/*
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.dashtube.app

import com.dashtube.app.onboarding.OnboardingStatus
import com.dashtube.app.onboarding.OnboardingStepper
import org.junit.Assert.assertEquals
import org.junit.Test

class OnboardingTest {

    @Test
    fun stepperClampsAtBounds() {
        assertEquals(0, OnboardingStepper.previousStep(0))
        assertEquals(1, OnboardingStepper.nextStep(0))
        assertEquals(3, OnboardingStepper.nextStep(3))
        assertEquals(2, OnboardingStepper.previousStep(3))
    }

    @Test
    fun countsCompletedPermissionsAccurately() {
        assertEquals(
            0,
            OnboardingStatus(
                notificationsGranted = false,
                otaInstallGranted = false,
                batteryUnrestricted = false
            ).completedPermissionCount
        )
        assertEquals(
            2,
            OnboardingStatus(
                notificationsGranted = true,
                otaInstallGranted = true,
                batteryUnrestricted = false
            ).completedPermissionCount
        )
    }
}
