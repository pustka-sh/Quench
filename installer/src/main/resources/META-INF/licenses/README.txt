The Quench installer is under the Apache License 2.0, in META-INF/LICENSE. It carries unmodified
copies of these jars, under bundle/, and copies them into the folders it installs into:

- Quench, the loader (sh.pustka.quench:quench), under the Apache License 2.0, in META-INF/LICENSE.
- Mixin, in Fabric's fork (net.fabricmc:sponge-mixin), under the MIT License. Its license is
  LICENSE.txt inside its jar.
- ASM (org.ow2.asm: asm, asm-analysis, asm-commons, asm-tree, asm-util), under the 3-clause BSD
  License, in ASM.txt here.

It contains nothing from Minecraft. Minecraft's server is downloaded from Mojang on the machine
it's installed on, and the official launcher downloads the game itself.
