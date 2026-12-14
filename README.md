# 📺 Phone Connect to TV

Application Android simple, style Google Home, pour **afficher l'écran de votre téléphone sur votre Google TV / Chromecast en un clic** — sans code, sans QR code.

## ⬇️ Télécharger l'APK

👉 **[Dernière version (APK)](../../releases/latest)** → téléchargez `PhoneConnectToTV.apk`, ouvrez-le sur votre téléphone et autorisez « Installer des applis inconnues ».

## Comment ça marche

1. Ouvrez l'app : votre TV apparaît automatiquement dans **Appareils à proximité**.
2. Touchez **Connecter** → Android demande une seule fois « Démarrer la capture » → touchez **Démarrer**.
3. C'est tout : votre écran s'affiche sur la TV. Touchez **Arrêter** (dans l'app ou dans la notification) pour couper.

Autres fonctions :
- **Vidéo / photo** : envoie un fichier du téléphone en qualité d'origine sur la TV (lecture fluide, sans délai d'écran).
- **Mode natif Android** : ouvre la duplication d'écran intégrée au téléphone (« Caster l'écran » / Smart View), sans latence, utile pour les jeux.
- **Mémoire du dernier appareil** : votre TV habituelle est toujours en tête de liste.

## Pourquoi il n'y a pas de code sur la TV

L'app utilise **Google Cast** (le même protocole que YouTube ou Netflix) avec le récepteur officiel gratuit de Google présent dans toutes les Google TV, Chromecast et TV « Chromecast intégré ». La découverte se fait automatiquement sur le réseau local : aucun appairage par code ou QR code n'est nécessaire, donc il n'y a plus de « le code n'apparaît pas ».

## TV branchée en Ethernet (pas en Wi‑Fi)

Aucun problème : la TV en câble et le téléphone en Wi‑Fi se voient **s'ils sont reliés à la même box**. Si la TV n'apparaît pas :

- le téléphone ne doit pas être sur le **Wi‑Fi invité** de la box ;
- désactivez **l'isolation Wi‑Fi / AP isolation** dans l'interface de la box si l'option existe ;
- un **répéteur, CPL ou routeur secondaire** configuré en mode routeur crée un réseau séparé : passez-le en mode « pont / bridge » ou « point d'accès » ;
- coupez le **VPN** du téléphone ;
- sur la TV : *Paramètres › Système › Cast* (ou *Chromecast intégré*) doit être sur « Toujours ».

## Limites connues

- Diffusion de l'écran : environ 2 à 4 secondes de décalage (c'est le cas de toutes les applis de ce type qui passent par le récepteur Google Cast). Pour du temps réel, utilisez le bouton « Mode natif Android ».
- Le son n'est pas transmis en mode écran (il reste sur le téléphone) ; il est transmis en mode « Vidéo / photo ».
- Compatible avec les TV Google Cast (Google TV, Android TV, Chromecast, TV avec Chromecast intégré).

## Compilation

L'APK est compilé automatiquement par GitHub Actions à chaque modification (`.github/workflows/build.yml`) et publié dans **Releases**. En local : `gradle :app:assembleRelease` (Android SDK 34, JDK 17).

> La clé de signature fournie dans `keystore/` est une clé de projet publique (pas de secret) qui permet d'installer les mises à jour par-dessus l'ancienne version.
