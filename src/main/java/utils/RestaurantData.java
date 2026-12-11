package utils;

/** The data of one restaurant. New ones are made by init.BaseRunner.nextRestaurant(). */
public record RestaurantData(String name, String owner, String email, String phone, String password) {
}
