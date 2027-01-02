package net.dries007.tfc.common.component.food;

/** Standalone model for the reflective boundary in tradeChecks only. */
public interface IFood {
    long getCreationDate();
    float getDecayDateModifier();
    boolean isRotten();
}
