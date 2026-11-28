{ pkgs, lib, ... }:

let
  jdk25 = pkgs.jdk25; # Minecraft 26.x requires Java 25

  # Native libs LWJGL/GLFW/OpenAL dlopen for runClient (NixOS has no global /usr/lib).
  runtimeLibs = with pkgs; [
    libGL
    vulkan-loader
    glfw3-minecraft
    openal
    libpulseaudio
    alsa-lib
    flite
    udev
    libxkbcommon
    wayland
    xorg.libX11
    xorg.libXext
    xorg.libXcursor
    xorg.libXrandr
    xorg.libXxf86vm
    xorg.libXi
  ];
in
{
  languages.java = {
    enable = true;
    jdk.package = jdk25;
    gradle.enable = false; # use the checked-in ./gradlew
  };

  # xorg-server provides Xvfb for the hidden display `test-client` runs the client gametest on.
  packages = [ pkgs.git pkgs.xorg.xorgserver ];

  env = {
    JDK25 = "${jdk25.home}";
    LD_LIBRARY_PATH = lib.makeLibraryPath runtimeLibs;
  };

  scripts = {
    run-client.exec = ''./gradlew :fabric-26.2:runClient "$@"'';
    run-server.exec = ''./gradlew :fabric-26.2:runServer --args=nogui "$@"'';
    test-server.exec = ''./gradlew :fabric-26.2:runGameTest "$@"'';
    # Client gametest on a hidden Xvfb display, muted; stops the run as soon as the log shows a crash.
    test-client.exec = ''./scripts/test-client.sh "$@"'';
  };
}
