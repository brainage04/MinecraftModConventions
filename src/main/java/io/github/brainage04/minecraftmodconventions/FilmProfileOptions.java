package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.AttackIndicatorStatus;
import net.minecraft.client.CameraType;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import net.minecraft.server.level.ParticleStatus;

import java.util.stream.Stream;

final class FilmProfileOptions {
    private FilmProfileOptions() {
    }

    static void read(Minecraft client, long[] out) {
        readOptions(client.options, out);
        out[FilmProfile.HIDE_GUI.ordinal()] = FilmProfile.encode(client.gui != null && client.gui.hud.isHidden());
        out[FilmProfile.SMART_CULL.ordinal()] = FilmProfile.encode(client.smartCull);
    }

    static void readOptions(Options options, long[] out) {
        out[FilmProfile.FOV.ordinal()] = options.fov().get();
        out[FilmProfile.FOV_EFFECT_SCALE.ordinal()] = FilmProfile.encode(options.fovEffectScale().get());
        out[FilmProfile.BOB_VIEW.ordinal()] = FilmProfile.encode(options.bobView().get());
        out[FilmProfile.DAMAGE_TILT_STRENGTH.ordinal()] = FilmProfile.encode(options.damageTiltStrength().get());
        out[FilmProfile.SCREEN_EFFECT_SCALE.ordinal()] = FilmProfile.encode(options.screenEffectScale().get());
        out[FilmProfile.DARKNESS_EFFECT_SCALE.ordinal()] = FilmProfile.encode(options.darknessEffectScale().get());
        out[FilmProfile.CAMERA_TYPE.ordinal()] = options.getCameraType().ordinal();
        out[FilmProfile.NOTIFICATION_DISPLAY_TIME.ordinal()] = FilmProfile.encode(options.notificationDisplayTime().get());
        out[FilmProfile.AUTO_SUGGESTIONS.ordinal()] = FilmProfile.encode(options.autoSuggestions().get());
        out[FilmProfile.SHOW_SUBTITLES.ordinal()] = FilmProfile.encode(options.showSubtitles().get());
        out[FilmProfile.GAMMA.ordinal()] = FilmProfile.encode(options.gamma().get());
        out[FilmProfile.GUI_SCALE.ordinal()] = options.guiScale().get();
        out[FilmProfile.RENDER_DISTANCE.ordinal()] = options.renderDistance().get();
        out[FilmProfile.SIMULATION_DISTANCE.ordinal()] = options.simulationDistance().get();
        out[FilmProfile.PARTICLES.ordinal()] = options.particles().get().ordinal();
        out[FilmProfile.CHUNK_SECTION_FADE_IN_TIME.ordinal()] = FilmProfile.encode(options.chunkSectionFadeInTime().get());
        out[FilmProfile.ENTITY_DISTANCE_SCALING.ordinal()] = FilmProfile.encode(options.entityDistanceScaling().get());
        out[FilmProfile.CLOUD_STATUS.ordinal()] = options.cloudStatus().get().ordinal();
        out[FilmProfile.BIOME_BLEND_RADIUS.ordinal()] = options.biomeBlendRadius().get();
        out[FilmProfile.AMBIENT_OCCLUSION.ordinal()] = FilmProfile.encode(options.ambientOcclusion().get());
        out[FilmProfile.ENTITY_SHADOWS.ordinal()] = FilmProfile.encode(options.entityShadows().get());
        out[FilmProfile.WEATHER_RADIUS.ordinal()] = options.weatherRadius().get();
        out[FilmProfile.ATTACK_INDICATOR.ordinal()] = options.attackIndicator().get().ordinal();
    }

    static boolean holds(Options options, OptionInstance<?> option) {
        return Stream.of(options.fov(), options.fovEffectScale(), options.bobView(), options.damageTiltStrength(),
                options.screenEffectScale(), options.darknessEffectScale(), options.notificationDisplayTime(),
                options.autoSuggestions(), options.showSubtitles(), options.gamma(), options.guiScale(), options.renderDistance(),
                options.simulationDistance(), options.particles(), options.chunkSectionFadeInTime(),
                options.entityDistanceScaling(), options.cloudStatus(), options.biomeBlendRadius(),
                options.ambientOcclusion(), options.entityShadows(), options.weatherRadius(), options.attackIndicator())
                .anyMatch(held -> held == option);
    }

    static void write(Minecraft client, FilmProfile setting, long value) {
        Options options = client.options;
        boolean flag = value != 0;
        int number = (int) value;
        double real = Double.longBitsToDouble(value);
        switch (setting) {
            case FOV -> options.fov().set(number);
            case FOV_EFFECT_SCALE -> options.fovEffectScale().set(real);
            case BOB_VIEW -> options.bobView().set(flag);
            case DAMAGE_TILT_STRENGTH -> options.damageTiltStrength().set(real);
            case SCREEN_EFFECT_SCALE -> options.screenEffectScale().set(real);
            case DARKNESS_EFFECT_SCALE -> options.darknessEffectScale().set(real);
            case CAMERA_TYPE -> options.setCameraType(CameraType.values()[number]);
            case NOTIFICATION_DISPLAY_TIME -> options.notificationDisplayTime().set(real);
            case HIDE_GUI -> {
                if (client.gui != null && client.gui.hud.isHidden() != flag) {
                    client.gui.hud.toggle();
                }
            }
            case SMART_CULL -> client.smartCull = flag;
            case AUTO_SUGGESTIONS -> options.autoSuggestions().set(flag);
            case SHOW_SUBTITLES -> options.showSubtitles().set(flag);
            case GAMMA -> options.gamma().set(real);
            case GUI_SCALE -> options.guiScale().set(number);
            case RENDER_DISTANCE -> options.renderDistance().set(number);
            case SIMULATION_DISTANCE -> options.simulationDistance().set(number);
            case PARTICLES -> options.particles().set(ParticleStatus.values()[number]);
            case CHUNK_SECTION_FADE_IN_TIME -> options.chunkSectionFadeInTime().set(real);
            case ENTITY_DISTANCE_SCALING -> options.entityDistanceScaling().set(real);
            case CLOUD_STATUS -> options.cloudStatus().set(CloudStatus.values()[number]);
            case BIOME_BLEND_RADIUS -> options.biomeBlendRadius().set(number);
            case AMBIENT_OCCLUSION -> options.ambientOcclusion().set(flag);
            case ENTITY_SHADOWS -> options.entityShadows().set(flag);
            case WEATHER_RADIUS -> options.weatherRadius().set(number);
            case ATTACK_INDICATOR -> options.attackIndicator().set(AttackIndicatorStatus.values()[number]);
        }
    }
}
