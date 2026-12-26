package net.rasanovum.viaromana.client.map;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.rasanovum.viaromana.api.group.GroupEmblem;
import net.rasanovum.viaromana.api.group.GroupTerritory;
import net.rasanovum.viaromana.path.DestinationIcon;
import net.rasanovum.viaromana.path.DestinationLinkType;
import org.jetbrains.annotations.Nullable;

@net.fabricmc.api.Environment(net.fabricmc.api.EnvType.CLIENT)
public record MapScope(UUID scopeId, BoundingBox bounds, List<MapElement> elements) {
    public sealed interface MapElement permits MapElement.DirectDestination, MapElement.Group {
        BlockPos position();

        String label();

        record DirectDestination(
                BlockPos position,
                String name,
                DestinationIcon icon,
                DestinationLinkType linkType,
                UUID owner)
                implements MapElement {
            @Override
            public String label() {
                return name;
            }
        }

        record Group(
                UUID id,
                @Nullable UUID parentId,
                String name,
                GroupEmblem emblem,
                BlockPos position,
                BoundingBox bounds,
                List<Group> children,
                List<DirectDestination> members,
                List<BlockPos> outlinePositions,
                int totalDestinations,
                @Nullable GroupTerritory territory,
                int color,
                List<String> lineageNames)
                implements MapElement {
            public Group {
                emblem = emblem == null ? GroupEmblem.defaultEmblem() : emblem;
                children = children == null ? List.of() : List.copyOf(children);
                members = members == null ? List.of() : List.copyOf(members);
                outlinePositions = outlinePositions == null || outlinePositions.isEmpty()
                        ? members.stream().map(DirectDestination::position).toList()
                        : List.copyOf(outlinePositions);
                lineageNames = lineageNames == null ? List.of(name) : List.copyOf(lineageNames);
            }

            public void visitGroups(Consumer<Group> visitor) {
                visitor.accept(this);
                for (Group child : children) child.visitGroups(visitor);
            }

            public boolean anyMember(Predicate<DirectDestination> predicate) {
                for (DirectDestination member : members) {
                    if (predicate.test(member)) return true;
                }
                for (Group child : children) {
                    if (child.anyMember(predicate)) return true;
                }
                return false;
            }

            @Override
            public String label() {
                return name;
            }
        }
    }
}
