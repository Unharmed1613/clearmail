# Each rule has its reason. No rule keeps more than it needs.

# Moshi reads this class of the mail core by reflection when a server rejects a token.
-keep class com.fsck.k9.mail.oauth.XOAuth2Response { *; }

# SLF4J, used by the HTTP client library, looks for a logger at run time. None is included, so nothing is logged.
-dontwarn org.slf4j.impl.StaticLoggerBinder
