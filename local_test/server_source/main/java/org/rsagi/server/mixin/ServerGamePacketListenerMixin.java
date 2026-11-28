package org.rsagi.server.mixin;

import net.minecraft.network.DisconnectionDetails;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.MinecraftServer;
import net.minecraft.network.Connection;
import org.rsagi.server.ServerGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Defense in depth for direct native handler calls and trusted replay. */
@Mixin(value = ServerGamePacketListenerImpl.class, remap = false)
public abstract class ServerGamePacketListenerMixin extends ServerCommonPacketListenerImpl {
    protected ServerGamePacketListenerMixin(MinecraftServer server, Connection connection, CommonListenerCookie cookie) {
        super(server, connection, cookie);
    }

    @Inject(method = "tick()V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$transportOnly(CallbackInfo ci) {
        if (ServerGate.controlOnly()) {
            keepConnectionAlive();
            ci.cancel();
        }
    }

    @Inject(method = "onDisconnect(Lnet/minecraft/network/DisconnectionDetails;)V", at = @At("HEAD"), require = 1)
    private void rsagi$registeredDisconnect(DisconnectionDetails details, CallbackInfo ci) {
        ServerGate.disconnected((ServerGamePacketListenerImpl) (Object) this);
    }

    @Inject(method = "handlePlayerInput(Lnet/minecraft/network/protocol/game/ServerboundPlayerInputPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handlePlayerInput(net.minecraft.network.protocol.game.ServerboundPlayerInputPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handlePlayerInput")) ci.cancel();
    }

    @Inject(method = "handleMoveVehicle(Lnet/minecraft/network/protocol/game/ServerboundMoveVehiclePacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleMoveVehicle(net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleMoveVehicle")) ci.cancel();
    }

    @Inject(method = "handleAcceptTeleportPacket(Lnet/minecraft/network/protocol/game/ServerboundAcceptTeleportationPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleAcceptTeleportPacket(net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleAcceptTeleportPacket")) ci.cancel();
    }

    @Inject(method = "handleAcceptPlayerLoad(Lnet/minecraft/network/protocol/game/ServerboundPlayerLoadedPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleAcceptPlayerLoad(net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleAcceptPlayerLoad")) ci.cancel();
    }

    @Inject(method = "handleRecipeBookSeenRecipePacket(Lnet/minecraft/network/protocol/game/ServerboundRecipeBookSeenRecipePacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleRecipeBookSeenRecipePacket(net.minecraft.network.protocol.game.ServerboundRecipeBookSeenRecipePacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleRecipeBookSeenRecipePacket")) ci.cancel();
    }

    @Inject(method = "handleBundleItemSelectedPacket(Lnet/minecraft/network/protocol/game/ServerboundSelectBundleItemPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleBundleItemSelectedPacket(net.minecraft.network.protocol.game.ServerboundSelectBundleItemPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleBundleItemSelectedPacket")) ci.cancel();
    }

    @Inject(method = "handleRecipeBookChangeSettingsPacket(Lnet/minecraft/network/protocol/game/ServerboundRecipeBookChangeSettingsPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleRecipeBookChangeSettingsPacket(net.minecraft.network.protocol.game.ServerboundRecipeBookChangeSettingsPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleRecipeBookChangeSettingsPacket")) ci.cancel();
    }

    @Inject(method = "handleSeenAdvancements(Lnet/minecraft/network/protocol/game/ServerboundSeenAdvancementsPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleSeenAdvancements(net.minecraft.network.protocol.game.ServerboundSeenAdvancementsPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleSeenAdvancements")) ci.cancel();
    }

    @Inject(method = "handleCustomCommandSuggestions(Lnet/minecraft/network/protocol/game/ServerboundCommandSuggestionPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleCustomCommandSuggestions(net.minecraft.network.protocol.game.ServerboundCommandSuggestionPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleCustomCommandSuggestions")) ci.cancel();
    }

    @Inject(method = "handleSetCommandBlock(Lnet/minecraft/network/protocol/game/ServerboundSetCommandBlockPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleSetCommandBlock(net.minecraft.network.protocol.game.ServerboundSetCommandBlockPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleSetCommandBlock")) ci.cancel();
    }

    @Inject(method = "handleSetCommandMinecart(Lnet/minecraft/network/protocol/game/ServerboundSetCommandMinecartPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleSetCommandMinecart(net.minecraft.network.protocol.game.ServerboundSetCommandMinecartPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleSetCommandMinecart")) ci.cancel();
    }

    @Inject(method = "handlePickItemFromBlock(Lnet/minecraft/network/protocol/game/ServerboundPickItemFromBlockPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handlePickItemFromBlock(net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handlePickItemFromBlock")) ci.cancel();
    }

    @Inject(method = "handlePickItemFromEntity(Lnet/minecraft/network/protocol/game/ServerboundPickItemFromEntityPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handlePickItemFromEntity(net.minecraft.network.protocol.game.ServerboundPickItemFromEntityPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handlePickItemFromEntity")) ci.cancel();
    }

    @Inject(method = "handleRenameItem(Lnet/minecraft/network/protocol/game/ServerboundRenameItemPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleRenameItem(net.minecraft.network.protocol.game.ServerboundRenameItemPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleRenameItem")) ci.cancel();
    }

    @Inject(method = "handleSetBeaconPacket(Lnet/minecraft/network/protocol/game/ServerboundSetBeaconPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleSetBeaconPacket(net.minecraft.network.protocol.game.ServerboundSetBeaconPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleSetBeaconPacket")) ci.cancel();
    }

    @Inject(method = "handleSetGameRule(Lnet/minecraft/network/protocol/game/ServerboundSetGameRulePacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleSetGameRule(net.minecraft.network.protocol.game.ServerboundSetGameRulePacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleSetGameRule")) ci.cancel();
    }

    @Inject(method = "handleSetStructureBlock(Lnet/minecraft/network/protocol/game/ServerboundSetStructureBlockPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleSetStructureBlock(net.minecraft.network.protocol.game.ServerboundSetStructureBlockPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleSetStructureBlock")) ci.cancel();
    }

    @Inject(method = "handleSetTestBlock(Lnet/minecraft/network/protocol/game/ServerboundSetTestBlockPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleSetTestBlock(net.minecraft.network.protocol.game.ServerboundSetTestBlockPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleSetTestBlock")) ci.cancel();
    }

    @Inject(method = "handleTestInstanceBlockAction(Lnet/minecraft/network/protocol/game/ServerboundTestInstanceBlockActionPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleTestInstanceBlockAction(net.minecraft.network.protocol.game.ServerboundTestInstanceBlockActionPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleTestInstanceBlockAction")) ci.cancel();
    }

    @Inject(method = "handleSetJigsawBlock(Lnet/minecraft/network/protocol/game/ServerboundSetJigsawBlockPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleSetJigsawBlock(net.minecraft.network.protocol.game.ServerboundSetJigsawBlockPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleSetJigsawBlock")) ci.cancel();
    }

    @Inject(method = "handleJigsawGenerate(Lnet/minecraft/network/protocol/game/ServerboundJigsawGeneratePacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleJigsawGenerate(net.minecraft.network.protocol.game.ServerboundJigsawGeneratePacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleJigsawGenerate")) ci.cancel();
    }

    @Inject(method = "handleSelectTrade(Lnet/minecraft/network/protocol/game/ServerboundSelectTradePacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleSelectTrade(net.minecraft.network.protocol.game.ServerboundSelectTradePacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleSelectTrade")) ci.cancel();
    }

    @Inject(method = "handleEditBook(Lnet/minecraft/network/protocol/game/ServerboundEditBookPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleEditBook(net.minecraft.network.protocol.game.ServerboundEditBookPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleEditBook")) ci.cancel();
    }

    @Inject(method = "handleEntityTagQuery(Lnet/minecraft/network/protocol/game/ServerboundEntityTagQueryPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleEntityTagQuery(net.minecraft.network.protocol.game.ServerboundEntityTagQueryPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleEntityTagQuery")) ci.cancel();
    }

    @Inject(method = "handleContainerSlotStateChanged(Lnet/minecraft/network/protocol/game/ServerboundContainerSlotStateChangedPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleContainerSlotStateChanged(net.minecraft.network.protocol.game.ServerboundContainerSlotStateChangedPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleContainerSlotStateChanged")) ci.cancel();
    }

    @Inject(method = "handleBlockEntityTagQuery(Lnet/minecraft/network/protocol/game/ServerboundBlockEntityTagQueryPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleBlockEntityTagQuery(net.minecraft.network.protocol.game.ServerboundBlockEntityTagQueryPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleBlockEntityTagQuery")) ci.cancel();
    }

    @Inject(method = "handleMovePlayer(Lnet/minecraft/network/protocol/game/ServerboundMovePlayerPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleMovePlayer(net.minecraft.network.protocol.game.ServerboundMovePlayerPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleMovePlayer")) ci.cancel();
    }

    @Inject(method = "handlePlayerAction(Lnet/minecraft/network/protocol/game/ServerboundPlayerActionPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handlePlayerAction(net.minecraft.network.protocol.game.ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handlePlayerAction")) ci.cancel();
    }

    @Inject(method = "handleUseItemOn(Lnet/minecraft/network/protocol/game/ServerboundUseItemOnPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleUseItemOn(net.minecraft.network.protocol.game.ServerboundUseItemOnPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleUseItemOn")) ci.cancel();
    }

    @Inject(method = "handleUseItem(Lnet/minecraft/network/protocol/game/ServerboundUseItemPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleUseItem(net.minecraft.network.protocol.game.ServerboundUseItemPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleUseItem")) ci.cancel();
    }

    @Inject(method = "handleTeleportToEntityPacket(Lnet/minecraft/network/protocol/game/ServerboundTeleportToEntityPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleTeleportToEntityPacket(net.minecraft.network.protocol.game.ServerboundTeleportToEntityPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleTeleportToEntityPacket")) ci.cancel();
    }

    @Inject(method = "handlePaddleBoat(Lnet/minecraft/network/protocol/game/ServerboundPaddleBoatPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handlePaddleBoat(net.minecraft.network.protocol.game.ServerboundPaddleBoatPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handlePaddleBoat")) ci.cancel();
    }

    @Inject(method = "handleSetCarriedItem(Lnet/minecraft/network/protocol/game/ServerboundSetCarriedItemPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleSetCarriedItem(net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleSetCarriedItem")) ci.cancel();
    }

    @Inject(method = "handleChat(Lnet/minecraft/network/protocol/game/ServerboundChatPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleChat(net.minecraft.network.protocol.game.ServerboundChatPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleChat")) ci.cancel();
    }

    @Inject(method = "handleChatCommand(Lnet/minecraft/network/protocol/game/ServerboundChatCommandPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleChatCommand(net.minecraft.network.protocol.game.ServerboundChatCommandPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleChatCommand")) ci.cancel();
    }

    @Inject(method = "handleSignedChatCommand(Lnet/minecraft/network/protocol/game/ServerboundChatCommandSignedPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleSignedChatCommand(net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleSignedChatCommand")) ci.cancel();
    }

    @Inject(method = "handleChatAck(Lnet/minecraft/network/protocol/game/ServerboundChatAckPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleChatAck(net.minecraft.network.protocol.game.ServerboundChatAckPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleChatAck")) ci.cancel();
    }

    @Inject(method = "handlePunch(Lnet/minecraft/network/protocol/game/ServerboundPunchPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handlePunch(net.minecraft.network.protocol.game.ServerboundPunchPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handlePunch")) ci.cancel();
    }

    @Inject(method = "handlePlayerCommand(Lnet/minecraft/network/protocol/game/ServerboundPlayerCommandPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handlePlayerCommand(net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handlePlayerCommand")) ci.cancel();
    }

    @Inject(method = "handlePingRequest(Lnet/minecraft/network/protocol/ping/ServerboundPingRequestPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handlePingRequest(net.minecraft.network.protocol.ping.ServerboundPingRequestPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handlePingRequest")) ci.cancel();
    }

    @Inject(method = "handleAttack(Lnet/minecraft/network/protocol/game/ServerboundAttackPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleAttack(net.minecraft.network.protocol.game.ServerboundAttackPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleAttack")) ci.cancel();
    }

    @Inject(method = "handleInteract(Lnet/minecraft/network/protocol/game/ServerboundInteractPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleInteract(net.minecraft.network.protocol.game.ServerboundInteractPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleInteract")) ci.cancel();
    }

    @Inject(method = "handleSpectatorAction(Lnet/minecraft/network/protocol/game/ServerboundSpectatorActionPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleSpectatorAction(net.minecraft.network.protocol.game.ServerboundSpectatorActionPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleSpectatorAction")) ci.cancel();
    }

    @Inject(method = "handleClientCommand(Lnet/minecraft/network/protocol/game/ServerboundClientCommandPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleClientCommand(net.minecraft.network.protocol.game.ServerboundClientCommandPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleClientCommand")) ci.cancel();
    }

    @Inject(method = "handleContainerClose(Lnet/minecraft/network/protocol/game/ServerboundContainerClosePacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleContainerClose(net.minecraft.network.protocol.game.ServerboundContainerClosePacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleContainerClose")) ci.cancel();
    }

    @Inject(method = "handleContainerClick(Lnet/minecraft/network/protocol/game/ServerboundContainerClickPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleContainerClick(net.minecraft.network.protocol.game.ServerboundContainerClickPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleContainerClick")) ci.cancel();
    }

    @Inject(method = "handlePlaceRecipe(Lnet/minecraft/network/protocol/game/ServerboundPlaceRecipePacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handlePlaceRecipe(net.minecraft.network.protocol.game.ServerboundPlaceRecipePacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handlePlaceRecipe")) ci.cancel();
    }

    @Inject(method = "handleContainerButtonClick(Lnet/minecraft/network/protocol/game/ServerboundContainerButtonClickPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleContainerButtonClick(net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleContainerButtonClick")) ci.cancel();
    }

    @Inject(method = "handleSetCreativeModeSlot(Lnet/minecraft/network/protocol/game/ServerboundSetCreativeModeSlotPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleSetCreativeModeSlot(net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleSetCreativeModeSlot")) ci.cancel();
    }

    @Inject(method = "handleSignUpdate(Lnet/minecraft/network/protocol/game/ServerboundSignUpdatePacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleSignUpdate(net.minecraft.network.protocol.game.ServerboundSignUpdatePacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleSignUpdate")) ci.cancel();
    }

    @Inject(method = "handlePlayerAbilities(Lnet/minecraft/network/protocol/game/ServerboundPlayerAbilitiesPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handlePlayerAbilities(net.minecraft.network.protocol.game.ServerboundPlayerAbilitiesPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handlePlayerAbilities")) ci.cancel();
    }

    @Inject(method = "handleClientInformation(Lnet/minecraft/network/protocol/common/ServerboundClientInformationPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleClientInformation(net.minecraft.network.protocol.common.ServerboundClientInformationPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleClientInformation")) ci.cancel();
    }

    @Inject(method = "handleChangeDifficulty(Lnet/minecraft/network/protocol/game/ServerboundChangeDifficultyPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleChangeDifficulty(net.minecraft.network.protocol.game.ServerboundChangeDifficultyPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleChangeDifficulty")) ci.cancel();
    }

    @Inject(method = "handleChangeGameMode(Lnet/minecraft/network/protocol/game/ServerboundChangeGameModePacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleChangeGameMode(net.minecraft.network.protocol.game.ServerboundChangeGameModePacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleChangeGameMode")) ci.cancel();
    }

    @Inject(method = "handleLockDifficulty(Lnet/minecraft/network/protocol/game/ServerboundLockDifficultyPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleLockDifficulty(net.minecraft.network.protocol.game.ServerboundLockDifficultyPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleLockDifficulty")) ci.cancel();
    }

    @Inject(method = "handleChatSessionUpdate(Lnet/minecraft/network/protocol/game/ServerboundChatSessionUpdatePacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleChatSessionUpdate(net.minecraft.network.protocol.game.ServerboundChatSessionUpdatePacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleChatSessionUpdate")) ci.cancel();
    }

    @Inject(method = "handleConfigurationAcknowledged(Lnet/minecraft/network/protocol/game/ServerboundConfigurationAcknowledgedPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleConfigurationAcknowledged(net.minecraft.network.protocol.game.ServerboundConfigurationAcknowledgedPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleConfigurationAcknowledged")) ci.cancel();
    }

    @Inject(method = "handleChunkBatchReceived(Lnet/minecraft/network/protocol/game/ServerboundChunkBatchReceivedPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleChunkBatchReceived(net.minecraft.network.protocol.game.ServerboundChunkBatchReceivedPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleChunkBatchReceived")) ci.cancel();
    }

    @Inject(method = "handleDebugSubscriptionRequest(Lnet/minecraft/network/protocol/game/ServerboundDebugSubscriptionRequestPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleDebugSubscriptionRequest(net.minecraft.network.protocol.game.ServerboundDebugSubscriptionRequestPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleDebugSubscriptionRequest")) ci.cancel();
    }

    @Inject(method = "handleCustomPayload(Lnet/minecraft/network/protocol/common/ServerboundCustomPayloadPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleCustomPayload(net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleCustomPayload")) ci.cancel();
    }

    @Inject(method = "handleClientTickEnd(Lnet/minecraft/network/protocol/game/ServerboundClientTickEndPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleClientTickEnd(net.minecraft.network.protocol.game.ServerboundClientTickEndPacket packet, CallbackInfo ci) {
        if (!ServerGate.ingress((ServerGamePacketListenerImpl) (Object) this, packet, "handleClientTickEnd")) ci.cancel();
    }
}
