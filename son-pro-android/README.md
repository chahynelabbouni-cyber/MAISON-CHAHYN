# Son Pro

Appli Android : dans la Galerie, **Partager → Son Pro**. Le son de la vidéo est nettoyé automatiquement (IA DeepFilterNet3, sur le téléphone, sans Internet) et une nouvelle vidéo apparaît dans la Galerie, album **Son Pro**. L'image est copiée telle quelle (pas de réencodage) et la vidéo est lue en flux, donc les grosses vidéos 4K/8K passent.

- Installer : `son-pro.apk` (Android 13+, arm64).
- Recompiler : `./build.sh` (Java 17, python3, curl ; pas besoin d'Android Studio).
- `keystore.p12` : clé de signature locale (mot de passe `sonpro123`), gardée pour que les mises à jour s'installent par-dessus.

Crédits : DeepFilterNet (Hendrik Schröter, MIT/Apache-2.0), ONNX Runtime (Microsoft, MIT).
