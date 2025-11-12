import { CapacitorConfig } from '@capacitor/cli';

const config: CapacitorConfig = {
  appId: 'org.readwithrobin.app',
  appName: 'Read With Robin',
  webDir: 'dist',
  server: {
    url: 'https://www.readwithrobin.org/version-test/main',
    androidScheme: 'https',
    hostname: 'www.readwithrobin.org',
    cleartext: false,
    allowNavigation: [
      'www.readwithrobin.org',
      'readwithrobin.org',
      '*.bubbleapps.io',
      '*.googleapis.com',
      '*.cloudfront.net',
      '*.stripe.com'
    ]
  },
  android: { allowMixedContent: false }
};

export default config;
