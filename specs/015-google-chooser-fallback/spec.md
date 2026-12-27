# Spec 015: Si la ventana de Google muere, entrar con Google sigue funcionando

> Rama: `fix/015-google-chooser-fallback` · Proyecto: `BaseLogin` (`:baselogin`) · Estado: hecho (4.1.0)
> Sale de `develop`. Nace en Bonyo (BONYO-026, BONYO-063, BONYO-064), 27-12-2026. Relacionado con
> `feature/014-auth-resilience` (tiempo máximo de la petición, en curso en otra sesión): **015 no
> repite el timeout**, lo usa.

## Qué pasa (medido, no supuesto)

Xiaomi 2511FPC34G, HyperOS, Android 17, Play Services 26.49.34, **12 cuentas de Google** en el móvil.
BaseLogin 4.0.0, botón explícito de Google (`Starting explicit Google button flow`):

1. `CredentialManager.getCredential` → `GoogleIdService` **responde bien** (`CREDENTIALS_RECEIVED`,
   «provider data size: 1»). La configuración de la app (client id web, SHA-1) es correcta.
2. Android lanza `com.google.android.gms/.identitycredentials.ui.CredentialChooserActivity` y su
   proceso **muere al arrancar**: `DeadObjectException: Failed to dispatch the ClientTransaction to
   dead process` → `Killing …:identitycredentials (adj 0): error during init`. En BONYO-026 el mismo
   móvil dio `TransactionTooLargeException: data parcel size 566968 bytes` (el paquete con las cuentas).
3. La petición **nunca vuelve**: ni resultado ni excepción. La Activity muerta queda como «resumed»,
   así que la app tampoco vuelve a `onResume`.
4. Cuando algo la corta, BaseLogin lo convierte en **cancelación del usuario**
   (`social token null for google.com -> SignInCancelled`): la app calla y parece que el botón «no hace
   nada».

No se arregla desde la app ni desde BaseLogin: es Play Services. Lo que sí se puede es **no depender
solo de esa ventana**.

## Qué se pide

1. **Plan B por la web.** Si la petición de Credential Manager no contesta en el tiempo de 014, o falla
   con un error que no es del usuario (`GetCredentialUnknownException`, `DeadObjectException`,
   `TransactionTooLargeException`, proveedor no disponible), entrar con Google por **Firebase Auth web
   OAuth** (`OAuthProvider("google.com")` en pestaña del navegador; `WebOAuthProviderAndroid` ya existe)
   en lugar de rendirse. Una sola vez por toque, sin bucles.
2. **Distinguir cancelar de fallar.** Solo `GetCredentialCancellationException` iniciada por el usuario
   es `SignInCancelled`. Lo demás llega a la app como un `AuthError` con causa (013): «la ventana de
   Google no se ha podido abrir», no silencio.
3. **Configurable por la app**: `GoogleSignInConfig(webFallback = true)` por defecto en Android; la app
   puede apagarlo.
4. Log con la causa real (sin PII: nada de correos ni nombres de cuentas).

## Aceptación

- Test: Credential Manager que nunca contesta → tras el timeout se intenta la web; si la web va bien,
  sesión iniciada.
- Test: `GetCredentialCancellationException` → `SignInCancelled`, sin plan B.
- Test: `GetCredentialUnknownException` → plan B; si también falla, `AuthError` descriptivo, no cancelado.
- En el Xiaomi de Gonzalo (12 cuentas): entrar con Google en Bonyo y Paparcar funciona.
- Publicar versión de BaseLogin y subirla en Bonyo y Paparcar (cada una en su ticket).

## Cómo quedó (27-12-2026)

- No hace falta el timeout de 014: se vigila el **foco**. Medido en el Xiaomi: con la ventana de Google
  muerta, el foco no sale nunca de la app; con una viva, pasa a Google. `awaitShown` corta la petición
  si en 5 s ninguna ventana de la app lo ha perdido; si ya lo perdió, nunca corta (el usuario elige con
  calma). Las ventanas de la app se leen con `WindowInspector` (API 29+), así cuentan sus diálogos.
- Hoja → diálogo → navegador (`androidWebFallback`, encendido por defecto). Probado en el Xiaomi: la hoja
  muere, a los ~4 s se abre el diálogo y Gonzalo entra en Bonyo. El paso del navegador no se ha podido
  probar en un móvil donde el diálogo también falle.
- `WebOAuthProviderAndroid` sin Activity ya no devuelve «cancelado» (null), sino un fallo.
- Se quitan `CredentialRequestTimeout`/`Outcome`: 4.0.0 los publicó sin usarlos.
