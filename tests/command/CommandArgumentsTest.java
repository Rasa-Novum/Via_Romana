import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.SerializableArgument;
import net.rasanovum.viaromana.command.ViaRomanaCommands;

public final class CommandArgumentsTest {
    public static void main(String[] args) throws Exception {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        ViaRomanaCommands.register(dispatcher);
        check(dispatcher.getRoot());
        var player = dispatcher.findNode(List.of("via_romana", "paths", "claim", "player"));
        var overwrite = (ArgumentCommandNode<?, ?>) player.getChild("overwrite");
        assert player.getCommand() != null && overwrite.getCommand() != null;
        for (boolean choice : List.of(true, false)) {
            assert Boolean.valueOf(choice).equals(overwrite.getType().parse(new StringReader(Boolean.toString(choice))));
        }
        System.out.println("Command argument validation passed");
    }

    private static void check(CommandNode<?> node) {
        if (node instanceof ArgumentCommandNode<?, ?> arg) {
            // Both loaders require serializable arguments when building the 26.4 command tree.
            SerializableArgument.castOrThrow(arg.getType());
        }
        node.getChildren().forEach(CommandArgumentsTest::check);
    }
}
