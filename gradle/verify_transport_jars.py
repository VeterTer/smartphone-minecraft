"""Fail on accidental dev JARs, incorrect Minecraft target, or missing resources."""
from pathlib import Path
from zipfile import ZipFile
import json, tomllib

p = Path(__file__).resolve().parents[1]
version = next(a.split("=", 1)[1] for a in (p/"gradle.properties").read_text().splitlines() if a.startswith("mod_version="))
for flavour in ["forge", "neoforge", "fabric"]:
    jar = p/flavour/"build"/"libs"/f"smartphone-{flavour}-1.20.1-{version}.jar"
    with ZipFile(jar) as z:
        names = set(z.namelist())
        required = {
            "dev/minephone/PhoneServer.class", "dev/minephone/client/PhoneClient.class",
            "dev/minephone/network/FragmentCodec.class","dev/minephone/VideoProfile.class",
            "dev/minephone/PhoneCameraGeometry.class","dev/minephone/mixin/PhoneCameraSurfaceMixin.class",
            "dev/minephone/VideoQuota.class","dev/minephone/client/PhoneVideoDiagnostics.class", "dev/minephone/mixin/PhoneCameraMixin.class",
            "dev/minephone/mixin/PhoneKeyPriority.class","dev/minephone/mixin/PhoneCallInputMixin.class",
            "dev/minephone/mixin/PhoneMovementKeyAccess.class","dev/minephone/client/PhoneLook.class",
            "dev/minephone/client/PhoneNotifications.class", "dev/minephone/HandsetFacing.class",
            "dev/minephone/client/PhoneWallpaper.class", "dev/minephone/client/PhoneCameraInput.class",
            "dev/minephone/mixin/PhoneCameraMouseMixin.class", "dev/minephone/mixin/PhoneCameraFocusMixin.class",
            "dev/minephone/voice/PhoneVoicePlugin.class", "smartphone.mixins.json",
            "dev/minephone/PhoneStorage.class", "dev/minephone/client/PhoneGallery.class",
            "dev/minephone/client/PhoneDisplay.class", "assets/smartphone/textures/phone/assembly.png",
            "assets/smartphone/sounds.json","assets/smartphone/sounds/ring_0.ogg","assets/smartphone/lang/en_us.json",
            "smartphone.refmap.json", "assets/smartphone/lang/ru_ru.json", "pack.mcmeta",
        }
        assert names >= required, names ^ required
        assert not any(s.startswith("de/maxhenkel/voicechat/") for s in names)
        config = json.loads(z.read("smartphone.mixins.json"))
        assert config["refmap"] == "smartphone.refmap.json" and config["package"] == "dev.minephone.mixin"
        assert {"PhoneKeyPriority","PhoneCallInputMixin","PhoneMovementKeyAccess","PhoneCameraSurfaceMixin","PhoneCameraMouseMixin","PhoneCameraFocusMixin"} <= set(config["client"])
        refmap = z.read("smartphone.refmap.json")
        assert b"keyPress" in refmap and b"getProjectionMatrix" in refmap and b"resizeDisplay" in refmap
        assert b"renderLevel" in refmap and (b"method_3188" in refmap if flavour == "fabric" else b"m_109089_" in refmap)
        if flavour == "fabric":
            meta = json.loads(z.read("fabric.mod.json"))
            assert meta["id"] == "smartphone" and meta["version"] == version and meta["depends"]["minecraft"] == "=1.20.1"
            assert "net/minecraft/class_" in z.read("dev/minephone/PhoneServer.class").decode("latin1")
            assert b"frames_v4" in z.read("dev/minephone/fabric/FabricPhone.class")
        else:
            assert b"MixinConfigs: smartphone.mixins.json" in z.read("META-INF/MANIFEST.MF")
            meta = tomllib.loads(z.read("META-INF/mods.toml").decode())
            assert meta["mods"][0]["modId"] == "smartphone" and meta["mods"][0]["version"] == version
            assert any(x["modId"] == "minecraft" and x["versionRange"] == "[1.20.1]" for x in meta["dependencies"]["smartphone"])
        assert z.testzip() is None
    print(jar.relative_to(p), "OK")
