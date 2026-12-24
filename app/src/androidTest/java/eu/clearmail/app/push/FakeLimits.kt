package eu.clearmail.app.push

class FakeLimits : PhoneLimits {
    @Volatile override var backgroundRestricted = false
    @Volatile override var batteryExempt = true
}
