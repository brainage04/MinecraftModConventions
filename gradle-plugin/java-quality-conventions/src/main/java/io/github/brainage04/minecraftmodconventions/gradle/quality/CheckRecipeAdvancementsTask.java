package io.github.brainage04.minecraftmodconventions.gradle.quality;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.IgnoreEmptyDirectories;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.InputFiles;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.gradle.work.DisableCachingByDefault;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

@DisableCachingByDefault(because = "It reads recipe and advancement JSON files and fails the build; it has no output to cache.")
public abstract class CheckRecipeAdvancementsTask extends DefaultTask {
    static final String GUIDANCE = """
            Every craftable recipe under data/<mod>/recipe needs:
              - a recipe-unlock advancement under data/<mod>/advancement/recipes that adds the recipe to \
            rewards.recipes and keeps an inventory_changed criterion for every ingredient together in one \
            requirements group, and
              - at least one visible progression advancement in the mod's advancement tree: an advancement outside \
            advancement/recipes with a display object whose hidden field is not true.
            The `-Pminecraftmodconventions.recipeAdvancements=false` opt-out is for library mods or mods with no \
            craftable recipes.""";

    @InputFiles
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getDataFiles();

    @InputFiles
    @IgnoreEmptyDirectories
    @PathSensitive(PathSensitivity.RELATIVE)
    public abstract ConfigurableFileCollection getSharedDataFiles();

    @Input
    public abstract Property<String> getModId();

    @Internal
    public abstract Property<String> getProjectDirectory();

    @OutputFile
    public abstract RegularFileProperty getReport();

    @TaskAction
    public void check() throws IOException {
        final String modId = getModId().getOrNull();
        if (modId == null || modId.isBlank()) {
            throw new GradleException("checkRecipeAdvancements requires the Gradle property 'mod_id'.");
        }
        final Path projectDir = Path.of(getProjectDirectory().get()).toAbsolutePath().normalize();
        final Map<String, RecipeInfo> recipes = new TreeMap<>();
        final List<AdvancementInfo> recipeAdvancements = new ArrayList<>();
        final List<String> progressionAdvancements = new ArrayList<>();
        final Map<String, Path> paths = new LinkedHashMap<>();
        collectPaths(projectDir, modId, getSharedDataFiles().getFiles(), paths);
        collectPaths(projectDir, modId, getDataFiles().getFiles(), paths);
        final List<String> relativePaths = new ArrayList<>(paths.keySet());
        relativePaths.sort(String::compareTo);
        for (final String relative : relativePaths) {
            final Path path = paths.get(relative);
            final String displayPath = displayPath(projectDir, path);
            final JsonElement root;
            try {
                root = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8));
            } catch (final JsonParseException exception) {
                throw new GradleException("Cannot parse " + displayPath + ": " + exception.getMessage(), exception);
            }
            if (!root.isJsonObject()) {
                throw new GradleException(displayPath + " must contain a JSON object.");
            }
            final JsonObject json = root.getAsJsonObject();
            if (relative.startsWith("recipe/") && relative.endsWith(".json")) {
                if (!isCraftingRecipe(json)) {
                    continue;
                }
                final String recipeId = modId + ":" + relative.substring("recipe/".length(), relative.length() - 5);
                recipes.put(recipeId, new RecipeInfo(recipeId, displayPath, ingredients(json)));
            } else if (relative.startsWith("advancement/recipes/") && relative.endsWith(".json")) {
                recipeAdvancements.add(AdvancementInfo.parse(displayPath, json));
            } else if (relative.startsWith("advancement/") && relative.endsWith(".json")
                    && isVisibleProgression(json)) {
                progressionAdvancements.add(displayPath);
            }
        }
        final List<String> failures = new ArrayList<>();
        for (final RecipeInfo recipe : recipes.values()) {
            final String missing = missingRecipeAdvancement(recipe, recipeAdvancements);
            if (missing != null) {
                failures.add("  " + recipe.displayPath() + ": " + missing);
            }
        }
        if (!recipes.isEmpty() && progressionAdvancements.isEmpty()) {
            failures.add("  data/" + modId + "/advancement: no visible progression advancement in the mod's "
                    + "advancement tree");
        }
        final Path reportPath = getReport().get().getAsFile().toPath();
        if (reportPath.getParent() != null) {
            Files.createDirectories(reportPath.getParent());
        }
        Files.writeString(reportPath,
                failures.isEmpty() ? "" : String.join("\n", failures) + "\n", StandardCharsets.UTF_8);
        if (!failures.isEmpty()) {
            throw new GradleException("Recipe or progression advancements are missing for mod '" + modId + "':\n"
                    + String.join("\n", failures) + "\n\n" + GUIDANCE);
        }
    }

    private static void collectPaths(final Path projectDir, final String modId, final Iterable<File> files,
            final Map<String, Path> paths) {
        final List<File> sorted = new ArrayList<>();
        files.forEach(sorted::add);
        sorted.sort(Comparator.comparing(File::getPath));
        for (final File file : sorted) {
            final Path path = file.toPath().toAbsolutePath().normalize();
            final String relative = modDataPath(path, modId);
            if (relative != null && (relative.startsWith("recipe/") || relative.startsWith("advancement/"))) {
                paths.put(relative, path);
            }
        }
    }

    private static String modDataPath(final Path path, final String modId) {
        final List<String> parts = new ArrayList<>();
        for (final Path part : path) {
            parts.add(part.toString());
        }
        for (int index = 0; index + 2 < parts.size(); index++) {
            if (parts.get(index).equals("data") && parts.get(index + 1).equals(modId)) {
                return String.join("/", parts.subList(index + 2, parts.size()));
            }
        }
        return null;
    }

    private static String displayPath(final Path projectDir, final Path path) {
        return path.startsWith(projectDir)
                ? projectDir.relativize(path).toString().replace(File.separatorChar, '/')
                : path.toString();
    }

    private static boolean isCraftingRecipe(final JsonObject json) {
        final String type = string(json.get("type"));
        return type != null && normalizeId(type).startsWith("minecraft:crafting_");
    }

    private static boolean isVisibleProgression(final JsonObject json) {
        final JsonElement display = json.get("display");
        if (display == null || !display.isJsonObject()) {
            return false;
        }
        final JsonElement hidden = display.getAsJsonObject().get("hidden");
        return hidden == null
                || !hidden.isJsonPrimitive()
                || !hidden.getAsJsonPrimitive().isBoolean()
                || !hidden.getAsBoolean();
    }

    private static List<Set<String>> ingredients(final JsonObject json) {
        final String type = normalizeId(string(json.get("type")));
        final List<JsonElement> values = new ArrayList<>();
        switch (type) {
            case "minecraft:crafting_shaped" -> addObjectValues(required(json, "key"), values);
            case "minecraft:crafting_shapeless" -> addArrayValues(required(json, "ingredients"), values);
            case "minecraft:crafting_dye" -> addFields(json, values, "target", "dye");
            case "minecraft:crafting_imbue" -> addFields(json, values, "source", "material");
            case "minecraft:crafting_transmute" -> addFields(json, values, "input", "material");
            case "minecraft:crafting_decorated_pot" -> addFields(json, values, "back", "left", "right", "front");
            case "minecraft:crafting_special_bookcloning" -> addFields(json, values, "source", "material");
            case "minecraft:crafting_special_mapextending" -> addFields(json, values, "map", "material");
            case "minecraft:crafting_special_firework_rocket" -> addFields(json, values, "shell", "fuel", "star");
            case "minecraft:crafting_special_firework_star" -> {
                addFields(json, values, "trail", "twinkle", "fuel", "dye");
                if (json.has("shapes")) {
                    addIfPresent(json.get("shapes"), values);
                }
            }
            case "minecraft:crafting_special_firework_star_fade" -> addFields(json, values, "target", "dye");
            case "minecraft:crafting_special_bannerduplicate" -> addFields(json, values, "banner");
            case "minecraft:crafting_special_shielddecoration" -> addFields(json, values, "banner", "target");
            case "minecraft:crafting_special_repairitem" -> {
            }
            default -> throw new GradleException("checkRecipeAdvancements does not know the ingredient fields of "
                    + type + "; add them to the gate instead of ignoring the recipe.");
        }
        final Set<Set<String>> unique = new LinkedHashSet<>();
        for (final JsonElement value : values) {
            final Set<String> options = itemOptions(value);
            if (!options.isEmpty()) {
                unique.add(Set.copyOf(options));
            }
        }
        return List.copyOf(unique);
    }

    private static JsonElement required(final JsonObject json, final String field) {
        final JsonElement value = json.get(field);
        if (value == null || value.isJsonNull()) {
            throw new GradleException("Crafting recipe is missing its '" + field + "' field.");
        }
        return value;
    }

    private static void addFields(final JsonObject json, final List<JsonElement> values, final String... fields) {
        for (final String field : fields) {
            addIfPresent(required(json, field), values);
        }
    }

    private static void addIfPresent(final JsonElement element, final List<JsonElement> values) {
        if (element != null && !element.isJsonNull()) {
            values.add(element);
        }
    }

    private static void addObjectValues(final JsonElement element, final List<JsonElement> values) {
        if (element != null && element.isJsonObject()) {
            for (final Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                addIfPresent(entry.getValue(), values);
            }
        }
    }

    private static void addArrayValues(final JsonElement element, final List<JsonElement> values) {
        if (element != null && element.isJsonArray()) {
            for (final JsonElement value : element.getAsJsonArray()) {
                addIfPresent(value, values);
            }
        }
    }

    private static Set<String> itemOptions(final JsonElement element) {
        final Set<String> options = new LinkedHashSet<>();
        collectItemOptions(element, options);
        return options;
    }

    private static void collectItemOptions(final JsonElement element, final Set<String> options) {
        if (element == null || element.isJsonNull()) {
            return;
        }
        if (element.isJsonPrimitive()) {
            final String value = element.getAsString().trim();
            if (!value.isEmpty()) {
                options.add(value.startsWith("#") ? "#" + normalizeId(value.substring(1)) : normalizeId(value));
            }
            return;
        }
        if (element.isJsonArray()) {
            for (final JsonElement value : element.getAsJsonArray()) {
                collectItemOptions(value, options);
            }
            return;
        }
        if (!element.isJsonObject()) {
            return;
        }
        final JsonObject object = element.getAsJsonObject();
        final JsonElement tag = object.get("tag");
        if (tag != null && tag.isJsonPrimitive()) {
            options.add("#" + normalizeId(tag.getAsString()));
        }
        for (final String field : List.of("item", "id", "items")) {
            final JsonElement value = object.get(field);
            if (value != null) {
                collectItemOptions(value, options);
            }
        }
    }

    private static void collectPredicateItems(final JsonElement element, final Set<String> items) {
        if (element == null || !element.isJsonArray()) {
            return;
        }
        for (final JsonElement predicateElement : element.getAsJsonArray()) {
            if (!predicateElement.isJsonObject()) {
                continue;
            }
            final JsonObject predicate = predicateElement.getAsJsonObject();
            final JsonElement value = predicate.get("items");
            if (value != null && value.isJsonPrimitive()) {
                final String id = value.getAsString().trim();
                if (!id.isEmpty()) {
                    items.add(id.startsWith("#") ? "#" + normalizeId(id.substring(1)) : normalizeId(id));
                }
            } else if (value != null && value.isJsonArray()) {
                for (final JsonElement item : value.getAsJsonArray()) {
                    final String id = string(item);
                    if (id != null && !id.trim().isEmpty()) {
                        items.add(id.startsWith("#") ? "#" + normalizeId(id.substring(1)) : normalizeId(id.trim()));
                    }
                }
            }
        }
    }

    private static String missingRecipeAdvancement(final RecipeInfo recipe, final List<AdvancementInfo> advancements) {
        final List<AdvancementInfo> matching = new ArrayList<>();
        for (final AdvancementInfo advancement : advancements) {
            if (advancement.rewardRecipes().contains(recipe.id())) {
                matching.add(advancement);
            }
        }
        if (matching.isEmpty()) {
            return "no recipe-unlock advancement under data/<mod>/advancement/recipes rewards " + recipe.id()
                    + " (ingredients: " + ingredientSummary(recipe.ingredients()) + ")";
        }
        for (final AdvancementInfo advancement : matching) {
            if (coversAllIngredients(advancement, recipe.ingredients())) {
                return null;
            }
        }
        return "recipe-unlock advancement for " + recipe.id()
                + " must require one minecraft:inventory_changed criterion for every ingredient "
                + "(" + ingredientSummary(recipe.ingredients()) + ") in one requirements group";
    }

    private static boolean coversAllIngredients(final AdvancementInfo advancement,
            final List<Set<String>> ingredients) {
        if (ingredients.isEmpty()) {
            return true;
        }
        for (final Set<String> ingredient : ingredients) {
            boolean guaranteed = false;
            for (final Set<String> group : advancement.requirementGroups()) {
                boolean matchesCurrent = false;
                boolean hasAlternative = false;
                for (final String criterionName : group) {
                    final CriteriaInfo criteria = advancement.criteria().get(criterionName);
                    if (criteria == null || !criteria.inventoryChanged()) {
                        continue;
                    }
                    if (criteria.items().stream().anyMatch(ingredient::contains)) {
                        matchesCurrent = true;
                    } else {
                        hasAlternative = true;
                    }
                }
                if (matchesCurrent && !hasAlternative) {
                    guaranteed = true;
                    break;
                }
            }
            if (!guaranteed) {
                return false;
            }
        }
        return true;
    }

    private static String ingredientSummary(final List<Set<String>> ingredients) {
        final List<String> parts = new ArrayList<>();
        for (final Set<String> ingredient : ingredients) {
            parts.add(String.join("|", ingredient));
        }
        return String.join(", ", parts);
    }

    private static String string(final JsonElement element) {
        return element != null && element.isJsonPrimitive() ? element.getAsString() : null;
    }

    private static String normalizeId(final String value) {
        return value.contains(":") ? value : "minecraft:" + value;
    }

    private record RecipeInfo(String id, String displayPath, List<Set<String>> ingredients) {
    }

    private record CriteriaInfo(boolean inventoryChanged, Set<String> items) {
    }

    private record AdvancementInfo(
            String displayPath,
            Set<String> rewardRecipes,
            Map<String, CriteriaInfo> criteria,
            List<Set<String>> requirementGroups
    ) {
        private static AdvancementInfo parse(final String displayPath, final JsonObject json) {
            final Set<String> rewardRecipes = new LinkedHashSet<>();
            final JsonElement rewards = json.get("rewards");
            if (rewards != null && rewards.isJsonObject()) {
                final JsonElement recipeRewards = rewards.getAsJsonObject().get("recipes");
                if (recipeRewards != null) {
                    final List<JsonElement> rewardValues = new ArrayList<>();
                    if (recipeRewards.isJsonArray()) {
                        for (final JsonElement reward : recipeRewards.getAsJsonArray()) {
                            rewardValues.add(reward);
                        }
                    } else {
                        rewardValues.add(recipeRewards);
                    }
                    for (final JsonElement reward : rewardValues) {
                        final String rewardId = reward.isJsonObject()
                                ? string(reward.getAsJsonObject().get("id"))
                                : string(reward);
                        if (rewardId != null) {
                            rewardRecipes.add(normalizeId(rewardId));
                        }
                    }
                }
            }
            final Map<String, CriteriaInfo> criteria = new LinkedHashMap<>();
            final JsonElement criteriaElement = json.get("criteria");
            if (criteriaElement != null && criteriaElement.isJsonObject()) {
                for (final Map.Entry<String, JsonElement> entry : criteriaElement.getAsJsonObject().entrySet()) {
                    if (!entry.getValue().isJsonObject()) {
                        continue;
                    }
                    final JsonObject criterion = entry.getValue().getAsJsonObject();
                    final String trigger = string(criterion.get("trigger"));
                    final boolean inventoryChanged = trigger != null
                            && "minecraft:inventory_changed".equals(normalizeId(trigger));
                    final Set<String> items = new LinkedHashSet<>();
                    if (inventoryChanged) {
                        final JsonElement conditions = criterion.get("conditions");
                        if (conditions != null && conditions.isJsonObject()) {
                            collectPredicateItems(conditions.getAsJsonObject().get("items"), items);
                        }
                    }
                    criteria.put(entry.getKey(), new CriteriaInfo(inventoryChanged, Set.copyOf(items)));
                }
            }
            final List<Set<String>> requirementGroups = new ArrayList<>();
            final JsonElement requirements = json.get("requirements");
            if (requirements != null && !requirements.isJsonNull()) {
                if (!requirements.isJsonArray() || requirements.getAsJsonArray().isEmpty()) {
                    throw new GradleException(displayPath + " has an invalid requirements array.");
                }
                for (final JsonElement groupElement : requirements.getAsJsonArray()) {
                    if (!groupElement.isJsonArray()) {
                        throw new GradleException(displayPath + " has a non-array requirements group.");
                    }
                    final Set<String> group = new LinkedHashSet<>();
                    for (final JsonElement criterionName : groupElement.getAsJsonArray()) {
                        final String name = string(criterionName);
                        if (name != null) {
                            group.add(name);
                        }
                    }
                    requirementGroups.add(group);
                }
            } else {
                for (final String criterionName : criteria.keySet()) {
                    requirementGroups.add(Set.of(criterionName));
                }
            }
            return new AdvancementInfo(displayPath, Set.copyOf(rewardRecipes), Map.copyOf(criteria),
                    List.copyOf(requirementGroups));
        }
    }
}
