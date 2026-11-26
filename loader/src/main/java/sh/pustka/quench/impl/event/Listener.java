package sh.pustka.quench.impl.event;

/**
 * One bound listener: an object LambdaMetafactory generates around a mod's static {@code @Listen}
 * method, so calling it is a direct call to that method.
 */
@FunctionalInterface
public interface Listener<E> {
    void accept(E event);
}
