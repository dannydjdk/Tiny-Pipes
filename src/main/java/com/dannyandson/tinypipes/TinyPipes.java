package com.dannyandson.tinypipes;

import com.dannyandson.tinypipes.setup.Registration;
import com.dannyandson.tinypipes.setup.RegistrationTinyRedstone;
import net.minecraft.world.item.DyeColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.Arrays;
import java.util.List;

@Mod(TinyPipes.MODID)
public class TinyPipes
{
    public static final String MODID = "tinypipes";
    public static final Logger LOGGER = LogManager.getLogger();

    // True when Refined Storage is installed. Gates all RS integration.
    public static boolean RS_LOADED = false;

    // True when Pretty Pipes with the pipe API is installed. Gates all PP integration.
    public static boolean PP_LOADED = false;

    // The default frequency for the pipes, used for redstone pipes
    public static final int defaultFrequency = 0x810E0C;
    // list of frequencies that can be used in the pipe : [0x810E0C,0,1,2,3,4,5,6,7,8,9,10,11,12,13,15]
    public static final List<Integer> possibleFrequencies = Arrays.stream(DyeColor.values()).map(dyeColor -> {
        if (dyeColor == DyeColor.RED) return defaultFrequency; // red is the default frequency
        return dyeColor.getId();
    }).toList();

    public TinyPipes(IEventBus modEventBus, ModContainer modContainer) {

        if(FMLEnvironment.dist.isClient()) {
            // Menu screen registration handled via @SubscribeEvent in ClientSetup
        }

        modEventBus.addListener(this::setup);

        modContainer.registerConfig(ModConfig.Type.SERVER, Config.SERVER_CONFIG);

        // Refined Storage is an optional dependency. Register its item + capability hook before the
        // deferred registers fire, but only when RS is present so its classes stay unloaded otherwise.
        RS_LOADED = ModList.get().isLoaded("refinedstorage");
        if (RS_LOADED) {
            Registration.registerRefinedStorageItems();
            modEventBus.addListener(com.dannyandson.tinypipes.setup.RefinedStorageIntegration::registerCapabilities);
        }

        // Same for Pretty Pipes which is optional too; version with API is checked for in neoforge.mods.toml.
        PP_LOADED = ModList.get().isLoaded("prettypipes");
        if (PP_LOADED) {
            Registration.registerPrettyPipesItems();
            modEventBus.addListener(com.dannyandson.tinypipes.setup.PrettyPipesIntegration::registerCapabilities);
        }

        Registration.register(modEventBus);
        if (ModList.get().isLoaded("tinyredstone"))
            RegistrationTinyRedstone.register();

        // Optional overlay-mod integration (The One Probe via IMC; Jade self-registers via @WailaPlugin).
        com.dannyandson.tinypipes.compat.CompatHandler.register();
    }

    private void setup(final FMLCommonSetupEvent event)
    {
        if (ModList.get().isLoaded("tinyredstone"))
            RegistrationTinyRedstone.registerPanelCells();
        Registration.registerFullPipeItems();
    }
}