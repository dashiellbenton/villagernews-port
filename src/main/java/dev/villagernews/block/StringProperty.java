package dev.villagernews.block;

import java.util.List;
import java.util.Optional;
import net.minecraft.world.level.block.state.properties.Property;

/** A block state property over a fixed list of names, for Bedrock string, number and true/false states. */
public final class StringProperty extends Property<String> {
    private final List<String> values;

    public StringProperty(String name, List<String> values) {
        super(name, String.class);
        this.values = List.copyOf(values);
    }

    @Override
    public List<String> getPossibleValues() {
        return values;
    }

    @Override
    public String getName(String value) {
        return value;
    }

    @Override
    public Optional<String> getValue(String name) {
        return values.contains(name) ? Optional.of(name) : Optional.empty();
    }

    @Override
    public int getInternalIndex(String value) {
        return values.indexOf(value);
    }

    @Override
    public boolean equals(Object o) {
        return this == o || (o instanceof StringProperty p && super.equals(p) && values.equals(p.values));
    }

    @Override
    public int generateHashCode() {
        return 31 * super.generateHashCode() + values.hashCode();
    }
}
