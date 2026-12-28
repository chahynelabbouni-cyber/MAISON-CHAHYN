# Chahyn PC

Contrôle ton PC Windows depuis ton Galaxy. Deux morceaux : l'appli Android (`telecommande/`) et le programme du PC (`pc/`).

## Installer

1. Sur le PC, ouvre [la page de téléchargement](https://github.com/chahynelabbouni-cyber/MAISON-CHAHYN/releases/tag/chahyn-pc) et lance **ChahynPC-Windows.exe**.
   Windows affiche « Windows a protégé votre ordinateur » parce que le programme n'est pas signé : *Informations complémentaires* → *Exécuter quand même*.
   Puis autorise l'accès aux **réseaux privés**.
2. Sur le téléphone, installe **ChahynPC.apk** depuis la même page.
3. Dans l'appli, touche **Scanner le QR code** et vise l'écran du PC.

## Hors de la maison

Installe [Tailscale](https://tailscale.com/download) sur le PC et le téléphone avec le même compte, puis ouvre l'appli une fois à la maison. N'ouvre jamais le port 47810 sur ta box.

## Sécurité

- Connexion chiffrée (TLS) ; le téléphone n'accepte que le certificat de ton PC.
- Le code d'association dure 5 minutes, sert une seule fois et se bloque après 5 erreurs.
- Chaque téléphone a son propre accès, retirable dans la fenêtre du PC.
- Le PC affiche une notification quand un téléphone se connecte.

## Limites

- PC éteint ou en veille : seul le réveil par le réseau (Wake-on-LAN) peut marcher, depuis le même réseau.
- Écran verrouillé et fenêtres « administrateur » (UAC) : Windows interdit de les voir ou de les contrôler.
- Le son du PC n'est pas transmis au téléphone.

## Développer

`python pc/run.py --demo --headless` lance un faux PC sans effet réel. Tests : `python -m unittest discover -s pc/tests`.
