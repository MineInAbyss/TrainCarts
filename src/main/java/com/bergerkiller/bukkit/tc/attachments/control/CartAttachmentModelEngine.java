package com.bergerkiller.bukkit.tc.attachments.control;

import com.bergerkiller.bukkit.common.config.ConfigurationNode;
import com.bergerkiller.bukkit.common.map.MapEventPropagation;
import com.bergerkiller.bukkit.common.map.MapTexture;
import com.bergerkiller.bukkit.common.map.widgets.MapWidgetTabView;
import com.bergerkiller.bukkit.common.map.widgets.MapWidgetText;
import com.bergerkiller.bukkit.common.math.Matrix4x4;
import com.bergerkiller.bukkit.common.math.Quaternion;
import com.bergerkiller.bukkit.common.math.Vector3;
import com.bergerkiller.bukkit.tc.TrainCarts;
import com.bergerkiller.bukkit.tc.Util;
import com.bergerkiller.bukkit.tc.attachments.animation.AnimationOptions;
import com.bergerkiller.bukkit.tc.attachments.api.Attachment;
import com.bergerkiller.bukkit.tc.attachments.api.AttachmentAnchor;
import com.bergerkiller.bukkit.tc.attachments.api.AttachmentType;
import com.bergerkiller.bukkit.tc.attachments.api.AttachmentTypeRegistry;
import com.bergerkiller.bukkit.tc.attachments.helper.HelperMethods;
import com.bergerkiller.bukkit.tc.attachments.ui.MapWidgetAttachmentNode;
import com.bergerkiller.bukkit.tc.attachments.ui.MapWidgetSelectionBox;
import com.bergerkiller.bukkit.tc.attachments.ui.menus.PositionMenu;
import com.ticxo.modelengine.api.ModelEngineAPI;
import com.ticxo.modelengine.api.animation.BlueprintAnimation;
import com.ticxo.modelengine.api.animation.handler.AnimationHandler;
import com.ticxo.modelengine.api.animation.property.IAnimationProperty;
import com.ticxo.modelengine.api.entity.Dummy;
import com.ticxo.modelengine.api.generator.blueprint.BlueprintBone;
import com.ticxo.modelengine.api.generator.blueprint.ModelBlueprint;
import com.ticxo.modelengine.api.model.ActiveModel;
import com.ticxo.modelengine.api.model.bone.ModelBone;
import com.ticxo.modelengine.api.model.bone.behavior.AbstractBoneBehavior;
import com.ticxo.modelengine.api.model.bone.behavior.BoneBehaviorData;
import com.ticxo.modelengine.api.model.bone.behavior.BoneBehaviorType;
import org.bukkit.entity.Player;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Collections;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * References ModelEngine classes directly, so must not be loaded while the ModelEngine plugin is not enabled
 */
public class CartAttachmentModelEngine extends CartAttachment {
    // Same as ModelEngine uses for its default states
    private static final double ANIMATION_LERP_SECONDS = 0.25;
    private static final double WALKING_DISTANCE_SQUARED = 0.01 * 0.01;

    private static final BoneBehaviorType<TransformBehavior> BEHAVIOR_TYPE =
            BoneBehaviorType.Builder.<TransformBehavior>of(null, null, "traincarts_transform").build();

    private static final AttachmentAnchor MODEL_BONE = new AttachmentAnchor("model bone") {
        @Override
        public void apply(Attachment attachment, Matrix4x4 transform) {
            if (attachment.getParent() instanceof CartAttachmentModelEngine) {
                transform.multiply(((CartAttachmentModelEngine) attachment.getParent()).anchorOffset);
            }
        }
    };

    public static final AttachmentType TYPE = new AttachmentType() {
        @Override
        public String getID() {
            return "MODELENGINE";
        }

        @Override
        public MapTexture getIcon(ConfigurationNode config) {
            return MapTexture.loadPluginResource(TrainCarts.plugin, "com/bergerkiller/bukkit/tc/textures/attachments/model.png");
        }

        @Override
        public Attachment createController(ConfigurationNode config) {
            return new CartAttachmentModelEngine();
        }

        @Override
        public void getDefaultConfig(ConfigurationNode config) {
            config.set("modelId", "");
            config.set("idleAnimation", "");
            config.set("anchorBone", "");
        }

        @Override
        public void onRegister(AttachmentTypeRegistry registry) {
            AttachmentAnchor.register(MODEL_BONE);
        }

        @Override
        public void onUnregister(AttachmentTypeRegistry registry) {
            AttachmentAnchor.unregister(MODEL_BONE);
        }

        @Override
        public void createAppearanceTab(MapWidgetTabView.Tab tab, MapWidgetAttachmentNode attachment) {
            addSelector(tab, attachment, 3, "Model", "modelId",
                    () -> ModelEngineAPI.getAPI().getModelRegistry().getKeys());
            addSelector(tab, attachment, 26, "Idle animation", "idleAnimation",
                    () -> getModelKeys(attachment, ModelBlueprint::getAnimations));
            addSelector(tab, attachment, 49, "Anchor bone", "anchorBone",
                    () -> getModelKeys(attachment, ModelBlueprint::getFlatMap));
        }

        @Override
        public void createPositionMenu(PositionMenu.Builder builder) {
            builder.addSizeBox();
        }
    };

    private static Iterable<String> getModelKeys(MapWidgetAttachmentNode attachment, Function<ModelBlueprint, Map<String, ?>> getter) {
        ModelBlueprint blueprint = ModelEngineAPI.getBlueprint(attachment.getConfig().get("modelId", ""));
        return (blueprint == null) ? Collections.emptySet() : getter.apply(blueprint).keySet();
    }

    private static void addSelector(
            MapWidgetTabView.Tab tab, MapWidgetAttachmentNode attachment, int y,
            String label, String key, Supplier<Iterable<String>> options
    ) {
        tab.addWidget(new MapWidgetText()).setText(label).setBounds(0, y, 100, 10);
        tab.addWidget(new MapWidgetSelectionBox() {
            @Override
            public void onAttached() {
                super.onAttached();
                updateItems();
            }

            @Override
            public void onFocus() {
                super.onFocus();
                updateItems(); // Another model may have been selected
            }

            private void updateItems() {
                String selected = attachment.getConfig().get(key, "");
                TreeSet<String> items = new TreeSet<>();
                items.add("");
                items.add(selected);
                options.get().forEach(items::add);

                clearItems();
                items.forEach(this::addItem);
                setSelectedItem(selected);
            }

            @Override
            public void onSelectedItemChanged() {
                if (!getSelectedItem().equals(attachment.getConfig().get(key, ""))) {
                    attachment.getConfig().set(key, getSelectedItem());
                    sendStatusChange(MapEventPropagation.DOWNSTREAM, "changed", attachment);
                }
            }
        }).setBounds(0, y + 9, 100, 12);
    }

    private String modelId;
    private String idleAnimation;
    private String anchorBone;
    private Dummy<Void> dummy;
    private ActiveModel activeModel;

    // Exchanged with the ModelEngine threads, never modify these instances
    private volatile Vector3f size;
    private volatile Quaternionf rotation = new Quaternionf();
    private volatile Matrix4x4 anchorOffset = new Matrix4x4();

    // Only used on the ModelEngine threads
    private Quaternionf modelRotation = rotation;

    @Override
    public void onAttached() {
        modelId = getConfig().get("modelId", "");
        idleAnimation = getConfig().get("idleAnimation", "");
        anchorBone = getConfig().get("anchorBone", "");
        dummy = new Dummy<>();
        dummy.setDetectingPlayers(false);
    }

    @Override
    public void onDetached() {
        dummy.setRemoved(true);
        activeModel = null;
    }

    @Override
    public boolean checkCanReload(ConfigurationNode config) {
        return modelId.equals(config.get("modelId", ""))
                && idleAnimation.equals(config.get("idleAnimation", ""))
                && anchorBone.equals(config.get("anchorBone", ""));
    }

    @Override
    public void onLoad(ConfigurationNode config) {
        Vector3 size = getConfiguredPosition().size;
        this.size = new Vector3f((float) size.x, (float) size.y, (float) size.z);
    }

    @Override
    public void makeVisible(Player viewer) {
        dummy.setForceViewing(viewer, true);
    }

    @Override
    public void makeHidden(Player viewer) {
        dummy.setForceViewing(viewer, false);
    }

    @Override
    public void onFocus() {
        dummy.setGlowColor(Util.toColor(HelperMethods.getFocusGlowColor(this)).asRGB());
        dummy.setGlowing(true);
    }

    @Override
    public void onBlur() {
        dummy.setGlowing(false);
    }

    @Override
    public void onTransformChanged(Matrix4x4 transform) {
        Quaternion q = transform.getRotation();
        // Without yaw, because ModelEngine would add its own smoothed body yaw to the rotation
        dummy.setLocation(transform.toVector().toLocation(getManager().getWorld()));
        rotation = new Quaternionf(q.getX(), q.getY(), q.getZ(), q.getW());
    }

    @Override
    public void onTick() {
        // Missing until ModelEngine has loaded its models, and another instance after a reload
        ModelBlueprint blueprint = ModelEngineAPI.getBlueprint(modelId);
        if (blueprint != null && (activeModel == null || activeModel.getBlueprint() != blueprint)) {
            spawnModel(blueprint);
        }
        if (activeModel == null) {
            return;
        }

        dummy.setWalking(getTransform().toVector().distanceSquared(getPreviousTransform().toVector()) > WALKING_DISTANCE_SQUARED);

        AnimationHandler animations = activeModel.getAnimationHandler();
        if (!animations.isPlayingAnimation(idleAnimation)) {
            IAnimationProperty idle = animations.playAnimation(idleAnimation, ANIMATION_LERP_SECONDS, ANIMATION_LERP_SECONDS, 1.0, false);
            if (idle != null) {
                idle.setForceLoopMode(BlueprintAnimation.LoopMode.LOOP);
            }
        }
    }

    private void spawnModel(ModelBlueprint blueprint) {
        // The state machine handler ModelEngine can be configured to use plays one animation at a time,
        // which would make the idle animation and played animations cancel each other
        activeModel = ModelEngineAPI.createActiveModel(blueprint, null, ModelEngineAPI::createPriorityHandler);
        activeModel.setHitboxVisible(false);
        ModelEngineAPI.getOrCreateModeledEntity(dummy.getUUID(), () -> dummy)
                .addModel(activeModel, true).ifPresent(ActiveModel::destroy);
        for (ModelBone bone : activeModel.getBones().values()) {
            bone.addBoneBehavior(new TransformBehavior(bone));
        }
    }

    @Override
    public void onMove(boolean absolute) {
    }

    @Override
    public boolean playExternalAnimation(AnimationOptions options) {
        if (activeModel == null) {
            return false;
        }

        // ModelEngine cannot play in reverse, a negative speed freezes the animation
        double speed = Math.abs(options.getSpeed());
        AnimationHandler animations = activeModel.getAnimationHandler();
        IAnimationProperty animation = animations.playAnimation(
                options.getName(), ANIMATION_LERP_SECONDS, ANIMATION_LERP_SECONDS, speed, options.getReset());
        if (animation == null) {
            // Already playing and not reset, or this model has no such animation
            animation = animations.getAnimation(options.getName());
            if (animation == null) {
                return false;
            }
            animation.setSpeed(speed);
        }
        if (options.hasLoopOption()) {
            animation.setForceLoopMode(options.isLooped() ? BlueprintAnimation.LoopMode.LOOP : BlueprintAnimation.LoopMode.ONCE);
        }
        return true;
    }

    private class TransformBehavior extends AbstractBoneBehavior<TransformBehavior> {
        TransformBehavior(ModelBone bone) {
            super(bone, BEHAVIOR_TYPE, new BoneBehaviorData(Collections.emptyMap()));
        }

        @Override
        public void preGlobalCalculation() {
            if (bone.getParent() == null) {
                modelRotation = rotation;
                // ActiveModel.setScale() scales after this rotation, which skews models with a non-uniform size on slopes
                bone.getTransformMatrix().rotate(modelRotation).scale(size);
            }
        }

        @Override
        public void postGlobalCalculation() {
            if (bone.getBoneId().equals(anchorBone)) {
                BlueprintBone blueprint = bone.getBlueprintBone();
                Matrix4f restPose = new Matrix4f().scaling(size)
                        .translate(blueprint.getRotatedGlobalPosition())
                        .rotate(blueprint.getGlobalQuaternion());
                Matrix4f offset = new Matrix4f().rotation(modelRotation).invert()
                        .mul(bone.getTransformMatrix())
                        .mul(restPose.invert());

                Matrix4x4 result = new Matrix4x4();
                result.set(offset.transpose().get(new float[16])); // JOML is column-major
                anchorOffset = result;
            }
        }
    }
}
