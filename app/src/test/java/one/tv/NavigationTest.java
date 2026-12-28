package one.tv;
public class NavigationTest {
 @org.junit.Test public void runChecks() throws Exception { main(new String[0]); }
    public static void main(String[] args){
  Navigation n=new Navigation();
  n.show(Navigation.Screen.CHANNELS); n.selected();
  assert n.back(100)==Navigation.Back.SHOW_CHANNELS;
  n.selected(); assert n.back(110)==Navigation.Back.SHOW_CHANNELS;
  assert n.back(120)==Navigation.Back.WARN_EXIT;
  assert n.back(121)==Navigation.Back.EXIT;
  n.show(Navigation.Screen.CHANNELS);
  assert n.back(125)==Navigation.Back.WARN_EXIT;
  assert n.back(200)==Navigation.Back.EXIT;
  n.show(Navigation.Screen.HOME);assert n.back(1000)==Navigation.Back.WARN_EXIT;
  assert n.back(4000)==Navigation.Back.WARN_EXIT;
  n.show(Navigation.Screen.SETTINGS);assert n.back(4100)==Navigation.Back.SHOW_CHANNELS;
  assert n.back(4200)==Navigation.Back.WARN_EXIT;
  System.out.println("Navigation: OK");
 }
}
