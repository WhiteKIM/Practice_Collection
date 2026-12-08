package whitekim.practice.item.api;

public interface ItemGetApi<T> {
    T getItemInfo(Long itemId);
}
